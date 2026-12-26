use std::collections::VecDeque;

use anyhow::{Context, ensure};
use cap_project::{
    RedactCategory,
    redaction::{FaceShape, RedactionKey, RedactionRegion},
};
use ort::{session::Session, value::TensorRef};
use serde::Deserialize;

use crate::{
    analyze::{merge_overlapping, region_id, simplify_keys},
    image::{GrayImage, Rect, RgbImage},
    motion::{ChangeMap, Flow, Step},
    outline::{self, Outline},
};

#[derive(Deserialize)]
struct Thresholds {
    score_threshold: f32,
    nms_threshold: f32,
}

const MISS_SECONDS: f64 = 0.25;
/// Changed frames a new face is followed back through.
const HISTORY: usize = 900;
const TILE: f32 = 1216.;
const MARGIN: f32 = 16.;
const COARSE_STEP: f32 = 4.;
const COARSE_FACE: f32 = 192.;
const SMALL_FACE: f32 = 32.;
const PATCH: f32 = 96.;
/// While the page scrolls, faint small faces are looked at again on one scan
/// in this many: one that is found once stays covered.
const RECHECK_EVERY: u32 = 4;
/// Times a picture's edge is looked for before its face is taken to have none.
const OUTLINE_TRIES: u8 = 8;
/// Changes on screen to either side that a face's oval is steadied over.
const STEADY: usize = 6;

pub(crate) struct Tracks {
    segment: u32,
    to_track: f32,
    live: Vec<Track>,
    /// Faces that scrolled out of view, kept in step with the page: one coming
    /// back is hidden before enough of it shows to be detected.
    away: Vec<Face>,
    closed: Vec<Path>,
    pictures: Vec<Picture>,
    /// When the screen changed, and how the page moved each time.
    history: VecDeque<(f64, Option<Flow>)>,
}

struct Track {
    face: Face,
    path: Path,
    missing_since: Option<f64>,
    /// Whether all of the face was detected on this frame.
    whole: bool,
}

#[derive(Clone, Copy)]
struct Face {
    spot: Spot,
    /// The part of the screen the face scrolls in, once it has.
    pane: Option<Rect>,
    look: Look,
}

/// Where a face is, how far the page has carried it since it was first seen,
/// and which of the pictures it is in.
#[derive(Clone, Copy, PartialEq)]
struct Spot {
    rect: Rect,
    moved: (f32, f32),
    picture: usize,
}

impl Spot {
    fn follow(self, rect: Rect) -> Self {
        let by = |now: f32, last: f32| (now - last).round();
        Self {
            rect,
            moved: (
                self.moved.0 + by(rect.x, self.rect.x),
                self.moved.1 + by(rect.y, self.rect.y),
            ),
            ..self
        }
    }
}

/// The picture a face is in, where it was when the face was first seen.
#[derive(Default)]
struct Picture {
    outline: Option<Outline>,
    /// The face's width when all of the picture is hidden, not just the face.
    hidden: Option<f32>,
    tries: u8,
    /// How far the page had moved when its edge was last looked for.
    tried: (f32, f32),
    /// How far it had when the edge was last seen, and whether more of the
    /// picture has come out since it was found.
    seen: (f32, f32),
    grew: bool,
}

impl Picture {
    fn set(&mut self, outline: Outline, face: Rect, screen: Rect) {
        let small = (3. * face.w.max(face.h)).min(0.25 * screen.w.min(screen.h));
        let size = outline.rect.w.max(outline.rect.h);
        self.hidden = (outline.is_circle() || size <= small).then_some(face.w);
        self.outline = Some(outline);
    }
}

/// Where a face was, from each time on.
struct Path {
    stops: Vec<(f64, Spot)>,
    end: f64,
}

impl Path {
    fn at(&self, time: f64) -> Option<Spot> {
        let after = self.stops.partition_point(|(t, _)| *t <= time);
        self.stops[..after].last().map(|(_, spot)| *spot)
    }

    fn put(&mut self, time: f64, spot: Spot) {
        let at = self.stops.partition_point(|(t, _)| *t < time);
        match self.stops.get_mut(at) {
            Some(stop) if stop.0 == time => stop.1 = spot,
            _ => self.stops.insert(at, (time, spot)),
        }
    }
}

/// A few pixels of a face, to tell it from something else in its place.
#[derive(Clone, Copy)]
struct Look([Option<u8>; 64]);

impl Look {
    fn points(rect: Rect) -> impl Iterator<Item = (f32, f32)> {
        (0..64).map(move |i| {
            let (x, y) = ((i % 8) as f32 + 0.5, (i / 8) as f32 + 0.5);
            (rect.x + rect.w * x / 8., rect.y + rect.h * y / 8.)
        })
    }

    fn new(image: &GrayImage, rect: Rect, shows: impl Fn(f32, f32) -> bool) -> Self {
        let mut points = Self::points(rect);
        Self(std::array::from_fn(|_| {
            let (x, y) = points.next()?;
            shows(x, y).then(|| image.get(x as i32, y as i32))
        }))
    }

    /// Whether what shows at `rect` is still this face; `None` while too
    /// little of it shows to tell.
    fn matches(
        &self,
        image: &GrayImage,
        rect: Rect,
        shows: impl Fn(f32, f32) -> bool,
    ) -> Option<bool> {
        self.differs(image, rect, shows).map(|by| by <= 16.)
    }

    /// How far what shows at `rect` is from this face, for each pixel.
    fn differs(
        &self,
        image: &GrayImage,
        rect: Rect,
        shows: impl Fn(f32, f32) -> bool,
    ) -> Option<f32> {
        let (mut sum, mut count) = (0, 0);
        for (pixel, (x, y)) in self.0.iter().zip(Self::points(rect)) {
            if let Some(pixel) = pixel
                && shows(x, y)
            {
                sum += u32::from(pixel.abs_diff(image.get(x as i32, y as i32)));
                count += 1;
            }
        }
        (count >= 16).then(|| sum as f32 / count as f32)
    }
}

fn mask(rect: Rect, screen: Rect) -> Rect {
    rect.expand(rect.w * 0.38, rect.h * 0.39)
        .translate(0., -rect.h * 0.09)
        .overlap(&screen)
}

fn covers(outer: Rect, inner: Rect, screen: Rect) -> bool {
    let inner = mask(inner, screen);
    mask(outer, screen).intersection(&inner) >= 0.99 * inner.area()
}

impl Tracks {
    pub fn new(segment: u32, to_track: f32) -> Self {
        Self {
            segment,
            to_track,
            live: Vec::new(),
            away: Vec::new(),
            closed: Vec::new(),
            pictures: Vec::new(),
            history: VecDeque::from([(0., None)]),
        }
    }

    /// `rois` with every face they touch made whole: half a face detects as a
    /// smaller one.
    pub fn whole_faces(&self, rois: &[Rect], changed: &ChangeMap, image: &RgbImage) -> Vec<Rect> {
        let touched = self
            .live
            .iter()
            .map(|track| track.face.spot.rect)
            .filter(|rect| changed.intersects(rect.scale(self.to_track)))
            .map(|rect| {
                rect.expand(rect.w * 0.5, rect.h * 0.5)
                    .clamp_to(image.width, image.height)
            });
        merge_overlapping(rois.iter().copied().chain(touched).collect())
    }

    pub fn update(
        &mut self,
        time: f64,
        current: &GrayImage,
        flow: Option<Flow>,
        mut found: Vec<Rect>,
    ) {
        let screen = Rect::new(0., 0., current.width as f32, current.height as f32);
        let moved = flow.is_some();
        if moved {
            self.history.push_back((time, flow));
            if self.history.len() > HISTORY {
                self.history.pop_front();
            }
        }
        let flow = self
            .history
            .back()
            .and_then(|(_, flow)| flow.as_ref())
            .filter(|_| moved);
        let follow = |face: &Face| match flow {
            Some(flow) => flow.forward(face.spot.rect, face.pane),
            None => Some(Step::still(face.spot.rect, face.pane)),
        };
        let shows = |step: Step| {
            move |x: f32, y: f32| {
                screen.contains(x, y)
                    && step.pane.is_none_or(|pane| pane.contains(x, y))
                    && !flow.is_some_and(|flow| flow.blocks(step.way, x, y))
            }
        };

        let mut returned = Vec::new();
        self.away.retain_mut(|face| {
            let Some(step) = follow(face) else {
                return false;
            };
            (face.spot, face.pane) = (face.spot.follow(step.rect), step.pane);
            let rect = face.spot.rect;
            let back = face.look.matches(current, rect, shows(step));
            if back == Some(true) && !found.iter().any(|f| f.iou(&rect) > 0.25) {
                found.push(rect);
                returned.push(face.spot);
            }
            back.is_none() && near(rect, screen)
        });

        let mut grown = Vec::new();
        let mut live = Vec::with_capacity(self.live.len());
        for mut track in std::mem::take(&mut self.live) {
            let last = track.face.spot;
            // A dark face looks much the same a pixel or two on, so while it
            // seems not to have moved it is looked for where the page went.
            let differs = |step: Step| track.face.look.differs(current, step.rect, shows(step));
            let followed = follow(&track.face).map(|step| {
                let still = differs(step).filter(|by| step.way == 0 && *by > 1.);
                let others = flow.filter(|_| still.is_some());
                let others = others.into_iter().flat_map(|flow| flow.ways(step.rect));
                let near = others.filter_map(|step| Some((differs(step)?, step)));
                let best = near.min_by(|a, b| a.0.total_cmp(&b.0));
                best.filter(|(by, _)| still.is_some_and(|still| *by < 0.6 * still))
                    .map_or(step, |(_, step)| step)
            });
            let step = followed.unwrap_or(Step::still(last.rect, track.face.pane));
            let predicted = step.rect;
            let kept = followed.is_some()
                && (track.missing_since.is_none()
                    || track.face.look.matches(current, predicted, shows(step)) == Some(true));
            let best = found
                .iter()
                .enumerate()
                .map(|(i, face)| (i, predicted.iou(face)))
                .filter(|(_, iou)| *iou > 0.25)
                .max_by(|a, b| a.1.total_cmp(&b.1))
                .map(|(i, _)| found.swap_remove(i));
            let view = step.pane.map_or(screen, |pane| pane.overlap(&screen));
            let whole = predicted.intersection(&view) >= 0.99 * predicted.area();
            let next = match best {
                Some(face) if followed.is_none() || whole => face,
                Some(face) => predicted.union(&face),
                None => predicted,
            };
            track.face.spot = Spot {
                rect: next,
                ..last.follow(predicted)
            };
            track.face.pane = step.pane;
            track.whole = best.is_some() && whole;
            let left = best.is_none() && !Look::points(next).any(|(x, y)| shows(step)(x, y));
            if best.is_some() || kept {
                track.missing_since = None;
            }
            if left
                || (best.is_none()
                    && !kept
                    && time - *track.missing_since.get_or_insert(time) > MISS_SECONDS)
            {
                track.path.end = time;
                self.closed.push(track.path);
                if left {
                    self.away.push(track.face);
                }
                continue;
            }
            if track.whole {
                track.face.look = Look::new(current, next, shows(step));
            }
            if track.face.spot != last {
                track.path.put(time, track.face.spot);
            }
            if best.is_some() && followed.is_some() && !covers(predicted, next, screen) {
                grown.push(live.len());
            }
            live.push(track);
        }

        found.sort_by(|a, b| b.area().total_cmp(&a.area()));
        for rect in found {
            if live
                .iter()
                .any(|track| covers(track.face.spot.rect, rect, screen))
            {
                continue;
            }
            grown.push(live.len());
            let spot = returned
                .iter()
                .find(|spot| spot.rect == rect)
                .copied()
                .unwrap_or_else(|| {
                    self.pictures.push(Picture::default());
                    Spot {
                        rect,
                        moved: (0., 0.),
                        picture: self.pictures.len() - 1,
                    }
                });
            live.push(Track {
                face: Face {
                    spot,
                    pane: None,
                    look: Look::new(current, rect, |x, y| screen.contains(x, y)),
                },
                path: Path {
                    stops: vec![(time, spot)],
                    end: f64::INFINITY,
                },
                missing_since: None,
                whole: rect.intersection(&screen) >= 0.99 * rect.area(),
            });
        }
        self.live = live;
        for i in grown {
            self.fill_back(i, screen);
        }
    }

    /// Finds the pictures around the faces detected whole on this frame, and
    /// makes sure all are where the page took them. `fill` readies a part of
    /// `image`.
    pub fn outline(&mut self, time: f64, image: &mut RgbImage, fill: impl Fn(&mut RgbImage, Rect)) {
        let screen = Rect::new(0., 0., image.width as f32, image.height as f32);
        for track in &mut self.live {
            let spot = &mut track.face.spot;
            let face = spot.rect;
            let known = self.pictures[spot.picture].outline;
            let mut lost = false;
            if let Some(known) = known {
                let here = known.translate(spot.moved.0, spot.moved.1);
                let picture = &mut self.pictures[spot.picture];
                let by = |spot: &Spot, picture: &Picture| {
                    (spot.moved.0 - picture.seen.0, spot.moved.1 - picture.seen.1)
                };
                let (dx, dy) = by(spot, picture);
                fill(image, here.rect.expand(dx.abs() + 4., dy.abs() + 4.));
                if let Some((dx, dy)) = here.moved(image) {
                    if dx.abs().max(dy.abs()) >= 0.5 {
                        spot.moved = (spot.moved.0 + dx, spot.moved.1 + dy);
                        track.path.put(time, *spot);
                    }
                    let mut here = known.translate(spot.moved.0, spot.moved.1);
                    let by = by(spot, picture);
                    let grew = here.grow(image, by);
                    if by.0.abs().max(by.1.abs()) >= 1. {
                        picture.seen = spot.moved;
                    }
                    picture.tries = 0;
                    if here != known.translate(spot.moved.0, spot.moved.1) {
                        picture.set(here.translate(-spot.moved.0, -spot.moved.1), face, screen);
                    }
                    picture.grew |= grew;
                    if !(picture.grew && here.is_whole() && track.whole) {
                        continue;
                    }
                    picture.grew = false;
                } else {
                    lost = true;
                }
            }
            if !track.whole {
                continue;
            }
            let holds = |outline: &Outline| outline.rect.intersection(&face) >= 0.9 * face.area();
            let picture = &mut self.pictures[spot.picture];
            let (dx, dy) = (
                spot.moved.0 - picture.tried.0,
                spot.moved.1 - picture.tried.1,
            );
            let mut found = None;
            if picture.tries == 0
                || (picture.tries < OUTLINE_TRIES
                    && dx.abs().max(dy.abs()) > 0.25 * face.w.max(face.h))
            {
                picture.tries += 1;
                picture.tried = spot.moved;
                fill(image, outline::window(face));
                found = Outline::find(image, face)
                    .filter(holds)
                    .map(|found| found.translate(-spot.moved.0, -spot.moved.1));
            }
            if let Some(known) = self.pictures[spot.picture].outline {
                let here = known.translate(spot.moved.0, spot.moved.1);
                let same = found.is_some_and(|found| found.meets(&known));
                let better =
                    found.is_some_and(|found| !lost || found.rect.area() > known.rect.area());
                if (found.is_none() && holds(&here)) || (same && !better) || (!lost && !same) {
                    continue;
                }
                if !same {
                    self.pictures.push(Picture::default());
                    spot.picture = self.pictures.len() - 1;
                    track.path.put(time, *spot);
                }
            }
            if let Some(found) = found {
                let picture = &mut self.pictures[spot.picture];
                picture.seen = spot.moved;
                picture.set(found, face, screen);
            }
        }
    }

    /// Covers a face in the frames before it was found, for as long as the
    /// page can be followed back.
    fn fill_back(&mut self, i: usize, screen: Rect) {
        let Face {
            mut spot, mut pane, ..
        } = self.live[i].face;
        let mut earlier: Option<Path> = None;
        let mut hidden = false;
        for at in (1..self.history.len()).rev() {
            let (from, until) = (self.history[at - 1].0, self.history[at].0);
            let flow = self.history[at].1.as_ref();
            let Some(step) = flow.and_then(|flow| flow.back(spot.rect, pane)) else {
                break;
            };
            (spot, pane) = (spot.follow(step.rect), step.pane);
            let rect = spot.rect;
            if !near(rect, screen) {
                break;
            }
            let view = pane.map_or(screen, |pane| pane.overlap(&screen));
            if rect.intersection(&view) <= 0. {
                hidden = true;
                continue;
            }
            let apart = hidden || earlier.is_some();
            let in_picture = |own: Spot| {
                let picture = &self.pictures[own.picture];
                let outline = picture.outline.filter(|_| picture.hidden.is_some());
                outline.is_some_and(|outline| {
                    let shown = outline.rect.translate(own.moved.0, own.moved.1);
                    shown.intersection(&rect) >= 0.95 * rect.area()
                })
            };
            let hides = |path: &Path| {
                path.at(from).is_some_and(|own| {
                    covers(own.rect, rect, screen)
                        || in_picture(own)
                        || (apart && own.rect.iou(&rect) > 0.25)
                })
            };
            let ended = self.closed.iter().rev().take_while(|p| p.end >= until);
            if self.live.iter().map(|t| &t.path).chain(ended).any(hides) {
                break;
            }
            if std::mem::take(&mut hidden) {
                self.closed.extend(earlier.replace(Path {
                    stops: Vec::new(),
                    end: until,
                }));
            }
            let path = earlier.as_mut().unwrap_or(&mut self.live[i].path);
            let own = path.at(from);
            path.put(
                from,
                own.map_or(spot, |own| Spot {
                    rect: own.rect.union(&rect),
                    ..own
                }),
            );
        }
        self.closed.extend(earlier);
        self.closed.sort_by(|a, b| a.end.total_cmp(&b.end));
    }

    pub fn regions(&self, end: f64, w: f32, h: f32) -> impl Iterator<Item = RedactionRegion> + '_ {
        let live = self.live.iter().map(|track| &track.path);
        let paths = self.closed.iter().chain(live);
        paths.flat_map(move |path| {
            let hidden = |spot: &Spot| self.pictures[spot.picture].hidden.is_some();
            let parts = path
                .stops
                .chunk_by(move |a, b| hidden(&a.1) == hidden(&b.1))
                .collect::<Vec<_>>();
            let next = parts.iter().skip(1).map(|part| part[0].0);
            let ends = next.chain([path.end.min(end)]).collect::<Vec<_>>();
            parts.into_iter().zip(ends).map(move |(stops, end)| {
                let (boxes, shape) = self.shape(stops, w, h);
                let keys = keys(stops, &boxes, w, h);
                RedactionRegion {
                    id: region_id(self.segment, RedactCategory::Face, keys[0].t, &keys[0]),
                    segment: self.segment,
                    category: RedactCategory::Face,
                    start: keys[0].t,
                    end,
                    keys,
                    shape: Some(shape),
                }
            })
        })
    }

    /// What to hide at each stop: the whole picture, or an oval around the
    /// face that stays inside a larger one.
    fn shape(&self, stops: &[(f64, Spot)], w: f32, h: f32) -> (Vec<Rect>, FaceShape) {
        let outline = |spot: &Spot| {
            let outline = self.pictures[spot.picture].outline?;
            Some(outline.translate(spot.moved.0, spot.moved.1))
        };
        let outlines = stops.iter().map(|(_, spot)| outline(spot));
        let first = &self.pictures[stops[0].1.picture];
        if let (Some(face), Some(all)) =
            (first.hidden, outlines.clone().collect::<Option<Vec<_>>>())
        {
            let share = |o: &Outline| o.radius / o.rect.w.min(o.rect.h);
            let shape = FaceShape {
                radius: all.iter().map(share).min_by(f32::total_cmp),
                face: face / all[0].rect.w,
                within: Vec::new(),
            };
            return (all.iter().map(|o| o.rect).collect(), shape);
        }
        let screen = Rect::new(0., 0., w, h);
        let within = outlines.zip(stops).map(|(outline, (_, spot))| {
            outline.map_or(screen, |outline| outline.rect.union(&spot.rect))
        });
        let within = within.collect::<Vec<_>>();
        let shape = FaceShape {
            radius: None,
            face: 1. / 1.7,
            within: if within.iter().all(|r| *r == screen) {
                Vec::new()
            } else {
                keys(stops, &within, w, h)
            },
        };
        let still = stops
            .iter()
            .map(|(_, s)| s.rect.translate(-s.moved.0, -s.moved.1));
        let boxes = steady(&still.collect::<Vec<_>>())
            .into_iter()
            .zip(stops)
            .map(|(r, (_, s))| {
                Rect::new(r.x - 0.35 * r.w, r.y - 0.5 * r.h, 1.7 * r.w, 1.9 * r.h)
                    .translate(s.moved.0, s.moved.1)
            })
            .collect();
        (boxes, shape)
    }
}

/// A box that holds from each stop's time until the next one's.
fn keys(stops: &[(f64, Spot)], boxes: &[Rect], w: f32, h: f32) -> Vec<RedactionKey> {
    let mut keys = Vec::<RedactionKey>::with_capacity(stops.len() * 2);
    for ((t, _), rect) in stops.iter().zip(boxes) {
        if let Some(&last) = keys.last()
            && t - 1e-4 > last.t
        {
            keys.push(RedactionKey {
                t: t - 1e-4,
                ..last
            });
        }
        keys.push(RedactionKey {
            t: *t,
            x: rect.x / w,
            y: rect.y / h,
            w: rect.w / w,
            h: rect.h / h,
        });
    }
    simplify_keys(&keys, 0.02 / w, 0.02 / h)
}

/// Boxes that change smoothly, each still holding its own: the mean of what
/// holds all those near it.
fn steady(rects: &[Rect]) -> Vec<Rect> {
    let near = |i: usize| i.saturating_sub(STEADY)..(i + STEADY + 1).min(rects.len());
    let held = (0..rects.len())
        .map(|i| {
            let all = rects[near(i)].iter().copied();
            all.reduce(|a, b| a.union(&b)).unwrap_or_default()
        })
        .collect::<Vec<_>>();
    (0..rects.len())
        .map(|i| {
            let all = &held[near(i)];
            let mean =
                |side: fn(&Rect) -> f32| all.iter().map(side).sum::<f32>() / all.len() as f32;
            let (x, y) = (mean(|r| r.x), mean(|r| r.y));
            Rect::new(x, y, mean(Rect::right) - x, mean(Rect::bottom) - y)
        })
        .collect()
}

/// Whether a face out of view is still close enough to scroll back.
fn near(rect: Rect, screen: Rect) -> bool {
    rect.x.abs() < 4. * screen.w && rect.y.abs() < 4. * screen.h
}

/// Splits a side into tiles that share enough for every face the coarse pass
/// leaves out to sit whole inside one of them, clear of its edges.
fn tiles(start: f32, length: f32) -> impl Iterator<Item = (f32, f32)> + Clone {
    let shared = COARSE_FACE + 2. * MARGIN;
    let count = ((length - shared) / (TILE - shared)).ceil().max(1.);
    let size = ((length + (count - 1.) * shared) / count)
        .ceil()
        .min(length);
    (0..count as usize).map(move |i| {
        let offset = (i as f32 * (size - shared)).min(length - size);
        (start + offset, size)
    })
}

struct Candidate {
    score: f32,
    rect: Rect,
}

pub(crate) struct Detector {
    session: Session,
    thresholds: Thresholds,
    input: Vec<f32>,
    turn: u32,
}

impl Detector {
    pub fn load() -> anyhow::Result<Self> {
        let thresholds: Thresholds =
            serde_json::from_slice(include_bytes!("../assets/face-detector.json"))?;
        ensure!(
            (0.0..=1.0).contains(&thresholds.nms_threshold)
                && thresholds.score_threshold > 0.0
                && thresholds.score_threshold <= 1.0,
            "invalid face detector thresholds"
        );
        cap_camera_effects::initialize_onnx_runtime()?;
        Ok(Self {
            session: crate::model::session_builder(2, true)?
                .commit_from_memory(include_bytes!("../assets/face-detector.onnx"))
                .context("load the face detector")?,
            thresholds,
            input: Vec::new(),
            turn: 0,
        })
    }

    /// Faces in `rois`; `new` when they show something new, not a scroll.
    pub fn detect(
        &mut self,
        rgb: &RgbImage,
        rois: &[Rect],
        new: bool,
    ) -> anyhow::Result<Vec<Rect>> {
        self.turn = if new {
            0
        } else {
            (self.turn + 1) % RECHECK_EVERY
        };
        let accepted = self.thresholds.score_threshold;
        let mut found = Vec::new();
        for roi in rois {
            let (x, y) = (roi.x.floor(), roi.y.floor());
            let roi = Rect::new(x, y, roi.right().ceil() - x, roi.bottom().ceil() - y)
                .clamp_to(rgb.width, rgb.height);
            let mut small = Vec::new();
            for (y, h) in tiles(roi.y, roi.h) {
                for (x, w) in tiles(roi.x, roi.w) {
                    small.extend(self.scan(rgb, Rect::new(x, y, w, h), 1.)?);
                }
            }
            if roi.w.min(roi.h) >= COARSE_FACE {
                found.extend(
                    self.scan(rgb, roi, COARSE_STEP)?
                        .into_iter()
                        .filter(|c| c.rect.w.max(c.rect.h) >= COARSE_FACE),
                );
            }
            found.extend(small.extract_if(.., |c| c.score >= accepted));
            small.sort_by(|a, b| b.score.total_cmp(&a.score));
            let mut patches = Vec::<Rect>::new();
            for c in &small {
                if self.turn != 0 || patches.len() as f32 >= roi.area() / 250_000. {
                    break;
                }
                let covered = |r: &Rect| r.intersection(&c.rect) > 0.5 * c.rect.area();
                if c.rect.w.max(c.rect.h) <= SMALL_FACE
                    && !patches.iter().any(|p| p.intersection(&c.rect) > 0.)
                    && !found
                        .iter()
                        .any(|f| f.score >= accepted && covered(&f.rect))
                {
                    let x = c.rect.x + (c.rect.w - PATCH) * 0.5;
                    let y = c.rect.y + (c.rect.h - PATCH) * 0.5;
                    patches.push(Rect::new(
                        x.floor().clamp(0., (rgb.width as f32 - PATCH).max(0.)),
                        y.floor().clamp(0., (rgb.height as f32 - PATCH).max(0.)),
                        PATCH.min(rgb.width as f32),
                        PATCH.min(rgb.height as f32),
                    ));
                }
            }
            for patch in patches {
                found.extend(self.scan(rgb, patch, 0.5)?);
            }
        }
        found.retain(|c| c.score >= accepted);
        found.sort_by(|a, b| b.score.total_cmp(&a.score));
        let mut faces = Vec::<Rect>::new();
        for c in found {
            if !faces
                .iter()
                .any(|face| face.iou(&c.rect) > self.thresholds.nms_threshold)
            {
                faces.push(c.rect);
            }
        }
        Ok(faces)
    }

    /// Faces wholly inside `crop`, scanned at 1/`step` of its size.
    fn scan(&mut self, rgb: &RgbImage, crop: Rect, step: f32) -> anyhow::Result<Vec<Candidate>> {
        let cols = (crop.w / step).ceil() as usize;
        let rows = (crop.h / step).ceil() as usize;
        let width = cols.next_multiple_of(32);
        let height = rows.next_multiple_of(32);
        let plane = width * height;
        let margin = if step < 1. { 1. } else { MARGIN };
        self.input.clear();
        self.input.resize(3 * plane, 0.);
        if step == 1. {
            let (blue, rest) = self.input.split_at_mut(plane);
            let (green, red) = rest.split_at_mut(plane);
            for y in 0..rows {
                let from = ((crop.y as usize + y) * rgb.width as usize + crop.x as usize) * 3;
                let row = rgb.data[from..from + cols * 3].chunks_exact(3);
                let to = y * width..y * width + cols;
                let planes = red[to.clone()]
                    .iter_mut()
                    .zip(&mut green[to.clone()])
                    .zip(&mut blue[to]);
                for (pixel, ((red, green), blue)) in row.zip(planes) {
                    *red = f32::from(pixel[0]);
                    *green = f32::from(pixel[1]);
                    *blue = f32::from(pixel[2]);
                }
            }
        } else {
            rgb.resize_into_planes(crop, cols, rows, width, plane, &mut self.input, |_, v| v);
            let (red, rest) = self.input.split_at_mut(plane);
            red.swap_with_slice(&mut rest[plane..]);
        }
        let input = TensorRef::from_array_view(([1usize, 3, height, width], &*self.input))?;
        let outputs = self.session.run(ort::inputs!["input" => input])?;
        let mut found = Vec::new();
        for stride in [8, 16, 32] {
            let grid = width / stride;
            let anchors = grid * (height / stride);
            let head = |name: &str, channels: usize| -> anyhow::Result<&[f32]> {
                let name = format!("{name}_{stride}");
                let (shape, data) = outputs
                    .get(&name)
                    .with_context(|| format!("no face detector output {name}"))?
                    .try_extract_tensor::<f32>()?;
                ensure!(
                    **shape == [1, anchors as i64, channels as i64],
                    "unexpected {name} shape {shape:?}"
                );
                Ok(data)
            };
            let classes = head("cls", 1)?;
            let objects = head("obj", 1)?;
            let boxes = head("bbox", 4)?;
            let scale = stride as f32 * step;
            for (i, (class, object)) in classes.iter().zip(objects).enumerate() {
                let class = class.clamp(0., 1.);
                let score = (class * object.clamp(0., 1.)).sqrt();
                if class.max(score) < self.thresholds.score_threshold {
                    continue;
                }
                let b = &boxes[i * 4..];
                let w = b[2].exp() * scale;
                let h = b[3].exp() * scale;
                let rect = Rect::new(
                    ((i % grid) as f32 + b[0]) * scale + crop.x - w * 0.5,
                    ((i / grid) as f32 + b[1]) * scale + crop.y - h * 0.5,
                    w,
                    h,
                );
                let cut = (crop.x > 0. && rect.x < crop.x + margin)
                    || (crop.y > 0. && rect.y < crop.y + margin)
                    || (crop.right() < rgb.width as f32 && rect.right() > crop.right() - margin)
                    || (crop.bottom() < rgb.height as f32
                        && rect.bottom() > crop.bottom() - margin);
                if !cut && rect.clamp_to(rgb.width, rgb.height).area() > 0. {
                    found.push(Candidate { score, rect });
                }
            }
        }
        Ok(found)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn frame(y: usize) -> GrayImage {
        let mut frame = GrayImage::new(128, 256);
        for j in 0..24 {
            for i in 0..24 {
                frame.data[(y + j) * 128 + i + 40] = ((j * 41 + i * 7) % 256) as u8;
            }
        }
        frame
    }

    impl Tracks {
        fn show(
            &mut self,
            time: f64,
            last: Option<&GrayImage>,
            now: &GrayImage,
            changed: &ChangeMap,
            found: Vec<Rect>,
        ) {
            let last = last.filter(|_| !changed.is_empty());
            let flow = last.map(|last| Flow::between(last, now, changed, 1.));
            self.update(time, now, flow, found);
        }
    }

    #[test]
    fn a_partial_detection_inside_a_full_mask_does_not_need_a_second_exclusion() {
        let mut tracks = Tracks::new(0, 1.);
        let frame = frame(100);
        let changed = ChangeMap::full(128, 256);
        let face = Rect::new(30., 65., 70., 95.);
        let partial = Rect::new(52., 105., 22., 26.);
        tracks.show(0., None, &frame, &changed, vec![partial, face]);
        tracks.show(0.1, Some(&frame), &frame, &changed, vec![face, partial]);
        assert_eq!(tracks.regions(0.2, 128., 256.).count(), 1);
    }

    #[test]
    fn a_scrolling_face_stays_covered_between_detections() {
        let mut tracks = Tracks::new(0, 1.);
        let changed = ChangeMap::full(128, 256);
        let face = Rect::new(40., 100., 24., 24.);
        tracks.show(0., None, &frame(100), &changed, vec![face]);
        tracks.show(0.1, Some(&frame(100)), &frame(67), &changed, vec![]);
        tracks.show(
            0.2,
            Some(&frame(67)),
            &frame(34),
            &changed,
            vec![face.translate(0., -66.)],
        );
        let regions = tracks.regions(0.3, 128., 256.).collect::<Vec<_>>();
        assert_eq!(regions.len(), 1);
        for (time, y) in [(0., 100.), (0.09, 100.), (0.1, 67.), (0.2, 34.)] {
            let r = regions[0].rect_at(time).unwrap();
            assert!(r.y * 256. <= y - 10.);
            assert!((r.y + r.h) * 256. >= y + 28.);
        }
    }

    #[test]
    fn a_face_found_late_is_covered_since_it_came_into_view() {
        let mut tracks = Tracks::new(0, 1.);
        let changed = ChangeMap::full(128, 256);
        tracks.show(0., None, &frame(100), &changed, vec![]);
        tracks.show(0.1, Some(&frame(100)), &frame(67), &changed, vec![]);
        let face = Rect::new(40., 34., 24., 24.);
        tracks.show(0.2, Some(&frame(67)), &frame(34), &changed, vec![face]);
        let regions = tracks.regions(0.3, 128., 256.).collect::<Vec<_>>();
        assert_eq!(regions.len(), 1);
        for (time, y) in [(0., 100.), (0.09, 100.), (0.1, 67.), (0.2, 34.)] {
            let r = regions[0].rect_at(time).unwrap();
            assert!(r.y * 256. <= y && (r.y + r.h) * 256. >= y + 24.);
            assert!(r.h * 256. < 48.);
        }
    }

    #[test]
    fn an_edge_mask_reaches_back_to_entry_and_follows_a_reversal() {
        let mut tracks = Tracks::new(0, 1.);
        let changed = ChangeMap::full(128, 256);
        tracks.show(
            0.2,
            Some(&frame(0)),
            &frame(12),
            &changed,
            vec![Rect::new(40., 12., 24., 24.)],
        );
        tracks.show(0.3, Some(&frame(12)), &frame(50), &changed, vec![]);
        tracks.show(0.4, Some(&frame(50)), &frame(12), &changed, vec![]);
        let regions = tracks.regions(0.5, 128., 256.).collect::<Vec<_>>();
        assert_eq!(regions.len(), 1);
        assert!(regions[0].rect_at(0.1).unwrap().y <= 0.);
        let middle = regions[0].rect_at(0.3).unwrap();
        assert!(middle.y * 256. > 30. && (middle.y + middle.h) * 256. >= 74.);
        assert!(regions[0].rect_at(0.4).unwrap().y <= 0.);
    }

    #[test]
    fn a_mask_survives_a_short_miss_but_not_a_disappeared_face() {
        let mut tracks = Tracks::new(0, 1.);
        let changed = ChangeMap::full(128, 256);
        let face = Rect::new(40., 100., 24., 24.);
        let blank = GrayImage::new(128, 256);
        tracks.show(0., None, &frame(100), &changed, vec![face]);
        tracks.show(0.1, Some(&frame(100)), &blank, &changed, vec![]);
        tracks.show(0.3, Some(&blank), &frame(100), &changed, vec![face]);
        tracks.show(0.4, Some(&frame(100)), &blank, &changed, vec![]);
        tracks.show(0.7, Some(&blank), &blank, &ChangeMap::new(128, 256), vec![]);
        let regions = tracks.regions(1., 128., 256.).collect::<Vec<_>>();
        assert_eq!(regions.len(), 1);
        assert!(regions[0].rect_at(0.2).is_some());
        assert!(regions[0].rect_at(0.8).is_none());
    }

    #[test]
    fn a_face_that_scrolled_away_is_covered_as_it_comes_back() {
        let page = |top: i32| {
            let mut page = GrayImage::new(128, 256);
            for (x, y) in [(20, 40), (80, 40), (20, 150), (80, 150)] {
                for j in 0..24 {
                    for i in 0..24 {
                        if let Some(row) = (y + j - top).checked_mul(128).filter(|v| *v >= 0) {
                            page.data[(row + x + i) as usize] =
                                ((j * 41 + i * 7 + x + y) % 256) as u8;
                        }
                    }
                }
            }
            page
        };
        let faces = [(20., 40.), (80., 40.), (20., 150.), (80., 150.)];
        let mut tracks = Tracks::new(0, 1.);
        let changed = ChangeMap::full(128, 256);
        let found = faces.map(|(x, y)| Rect::new(x, y, 24., 24.));
        tracks.show(0., None, &page(0), &changed, found.to_vec());
        for (i, tops) in [0, 30, 70, 90, 60, 52].windows(2).enumerate() {
            let time = (i + 1) as f64 * 0.1;
            let (last, now) = (page(tops[0]), page(tops[1]));
            tracks.show(time, Some(&last), &now, &changed, vec![]);
        }
        let masks = tracks
            .regions(0.6, 128., 256.)
            .filter_map(|region| region.rect_at(0.55))
            .collect::<Vec<_>>();
        assert_eq!(masks.len(), 4);
        assert_eq!(
            masks
                .iter()
                .filter(|mask| mask.y <= 0. && (mask.y + mask.h) * 256. >= 12.)
                .count(),
            2
        );
    }

    #[test]
    fn a_picture_is_hidden_whole_and_moves_with_the_page() {
        let (w, h) = (400, 1200);
        let shown = |top: f32| {
            let mut image = crate::outline::tests::page(w, h);
            crate::outline::tests::draw(&mut image, [150, 110, 90], |x, y| {
                (x - 200.).hypot(y + top - 900.) <= 30.
            });
            image
        };
        let mut tracks = Tracks::new(0, 1.);
        let changed = ChangeMap::full(w, h);
        let tops = [0., 0., 48., 96., 144., 192.];
        let mut last = None::<GrayImage>;
        for (i, top) in tops.into_iter().enumerate() {
            let mut image = shown(top);
            let now = image.luma();
            let jitter = [0., 2., -2.][i % 3];
            let found = (i % 2 == 1).then(|| Rect::new(186. + jitter, 880. - top, 28., 36.));
            let time = i as f64 * 0.1;
            tracks.show(
                time,
                last.as_ref(),
                &now,
                &changed,
                found.into_iter().collect(),
            );
            tracks.outline(time, &mut image, |_, _| {});
            last = Some(now);
        }
        let regions = tracks.regions(0.6, w as f32, h as f32).collect::<Vec<_>>();
        assert_eq!(regions.len(), 1);
        let shape = regions[0].shape.as_ref().unwrap();
        assert_eq!((shape.radius, shape.within.len()), (Some(0.5), 0));
        let at = |time| regions[0].rect_at(time).unwrap();
        let first = at(0.1);
        for (i, top) in tops.into_iter().enumerate().skip(1) {
            let r = at(i as f64 * 0.1);
            let (left, up) = (r.x * w as f32, r.y * h as f32);
            assert!((left - 170.).abs() < 1.2 && (up - 870. + top).abs() < 1.2);
            assert!((r.w - first.w).abs() < 1e-6 && (left / w as f32 - first.x).abs() < 1e-6);
        }
    }

    #[test]
    fn steadied_boxes_still_hold_every_face() {
        let faces = (0..60)
            .map(|i| {
                let shake = [0., 3., -4., 1., -2.][i % 5];
                Rect::new(100. + i as f32 * 0.5 + shake, 80. - shake, 30. + shake, 40.)
            })
            .collect::<Vec<_>>();
        let steadied = steady(&faces);
        for (face, held) in faces.iter().zip(&steadied) {
            assert!(held.intersection(face) >= 0.999 * face.area());
        }
        for pair in steadied.windows(2) {
            assert!((pair[1].x - pair[0].x).abs() < 1.);
            assert!((pair[1].right() - pair[0].right()).abs() < 1.);
        }
    }

    #[test]
    fn tiles_hold_every_face_the_coarse_pass_skips() {
        for length in [90., 1080., 1217., 1920., 2160., 3840., 5120.] {
            let tiles = tiles(0., length).collect::<Vec<_>>();
            assert_eq!(tiles[0].0, 0.);
            assert!(tiles.iter().all(|(_, size)| *size <= TILE));
            assert_eq!(tiles.last().map(|(x, size)| x + size), Some(length));
            for pair in tiles.windows(2) {
                assert!(pair[0].0 + pair[0].1 - pair[1].0 >= COARSE_FACE + 2. * MARGIN);
            }
        }
    }
}
