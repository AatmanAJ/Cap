use std::collections::VecDeque;

use anyhow::{Context, ensure};
use cap_project::{
    RedactCategory,
    redaction::{RedactionKey, RedactionRegion},
};
use ort::{session::Session, value::TensorRef};
use serde::Deserialize;

use crate::{
    analyze::{merge_overlapping, region_id, simplify_keys},
    image::{GrayImage, Rect, RgbImage},
    motion::{ChangeMap, Flow, Step},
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

pub(crate) struct Tracks {
    segment: u32,
    to_track: f32,
    live: Vec<Track>,
    /// Faces that scrolled out of view, kept in step with the page: one coming
    /// back is hidden before enough of it shows to be detected.
    away: Vec<Face>,
    closed: Vec<Path>,
    /// When the screen changed, and how the page moved each time.
    history: VecDeque<(f64, Option<Flow>)>,
}

struct Track {
    face: Face,
    path: Path,
    missing_since: Option<f64>,
}

#[derive(Clone, Copy)]
struct Face {
    rect: Rect,
    /// The part of the screen the face scrolls in, once it has.
    pane: Option<Rect>,
    look: Look,
}

/// Where a face was, from each time on.
struct Path {
    stops: Vec<(f64, Rect)>,
    end: f64,
}

impl Path {
    fn at(&self, time: f64) -> Option<Rect> {
        let after = self.stops.partition_point(|(t, _)| *t <= time);
        self.stops[..after].last().map(|(_, rect)| *rect)
    }

    fn put(&mut self, time: f64, rect: Rect) {
        let at = self.stops.partition_point(|(t, _)| *t < time);
        match self.stops.get_mut(at) {
            Some(stop) if stop.0 == time => stop.1 = rect,
            _ => self.stops.insert(at, (time, rect)),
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
        let (mut sum, mut count) = (0, 0);
        for (pixel, (x, y)) in self.0.iter().zip(Self::points(rect)) {
            if let Some(pixel) = pixel
                && shows(x, y)
            {
                sum += u32::from(pixel.abs_diff(image.get(x as i32, y as i32)));
                count += 1;
            }
        }
        (count >= 16).then(|| sum <= count * 16)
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
            history: VecDeque::from([(0., None)]),
        }
    }

    /// `rois` with every face they touch made whole: half a face detects as a
    /// smaller one.
    pub fn whole_faces(&self, rois: &[Rect], changed: &ChangeMap, image: &RgbImage) -> Vec<Rect> {
        let touched = self
            .live
            .iter()
            .map(|track| track.face.rect)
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
            Some(flow) => flow.forward(face.rect, face.pane),
            None => Some(Step::still(face.rect, face.pane)),
        };
        let shows = |step: Step| {
            move |x: f32, y: f32| {
                screen.contains(x, y)
                    && step.pane.is_none_or(|pane| pane.contains(x, y))
                    && !flow.is_some_and(|flow| flow.blocks(step.way, x, y))
            }
        };

        self.away.retain_mut(|face| {
            let Some(step) = follow(face) else {
                return false;
            };
            (face.rect, face.pane) = (step.rect, step.pane);
            let back = face.look.matches(current, face.rect, shows(step));
            if back == Some(true) && !found.iter().any(|f| f.iou(&face.rect) > 0.25) {
                found.push(face.rect);
            }
            back.is_none() && near(face.rect, screen)
        });

        let mut grown = Vec::new();
        let mut live = Vec::with_capacity(self.live.len());
        for mut track in std::mem::take(&mut self.live) {
            let rect = track.face.rect;
            let followed = follow(&track.face);
            let step = followed.unwrap_or(Step::still(rect, track.face.pane));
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
            (track.face.rect, track.face.pane) = (next, step.pane);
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
            if best.is_some() && whole {
                track.face.look = Look::new(current, next, shows(step));
            }
            if next != rect {
                track.path.put(time, next);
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
                .any(|track| covers(track.face.rect, rect, screen))
            {
                continue;
            }
            grown.push(live.len());
            live.push(Track {
                face: Face {
                    rect,
                    pane: None,
                    look: Look::new(current, rect, |x, y| screen.contains(x, y)),
                },
                path: Path {
                    stops: vec![(time, rect)],
                    end: f64::INFINITY,
                },
                missing_since: None,
            });
        }
        self.live = live;
        for i in grown {
            self.fill_back(i, screen);
        }
    }

    /// Covers a face in the frames before it was found, for as long as the
    /// page can be followed back.
    fn fill_back(&mut self, i: usize, screen: Rect) {
        let Face {
            mut rect, mut pane, ..
        } = self.live[i].face;
        let mut earlier: Option<Path> = None;
        let mut hidden = false;
        for at in (1..self.history.len()).rev() {
            let (from, until) = (self.history[at - 1].0, self.history[at].0);
            let flow = self.history[at].1.as_ref();
            let Some(step) = flow.and_then(|flow| flow.back(rect, pane)) else {
                break;
            };
            (rect, pane) = (step.rect, step.pane);
            if !near(rect, screen) {
                break;
            }
            let view = pane.map_or(screen, |pane| pane.overlap(&screen));
            if rect.intersection(&view) <= 0. {
                hidden = true;
                continue;
            }
            let apart = hidden || earlier.is_some();
            let hides = |path: &Path| {
                path.at(from).is_some_and(|own| {
                    covers(own, rect, screen) || (apart && own.iou(&rect) > 0.25)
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
            path.put(from, own.map_or(rect, |own| own.union(&rect)));
        }
        self.closed.extend(earlier);
        self.closed.sort_by(|a, b| a.end.total_cmp(&b.end));
    }

    pub fn regions(&self, end: f64, w: f32, h: f32) -> impl Iterator<Item = RedactionRegion> + '_ {
        let live = self.live.iter().map(|track| &track.path);
        self.closed.iter().chain(live).map(move |path| {
            let mut keys = Vec::<RedactionKey>::with_capacity(path.stops.len() * 2);
            for (t, rect) in &path.stops {
                if let Some(&last) = keys.last()
                    && t - 1e-4 > last.t
                {
                    keys.push(RedactionKey {
                        t: t - 1e-4,
                        ..last
                    });
                }
                let mask = mask(*rect, Rect::new(0., 0., w, h));
                keys.push(RedactionKey {
                    t: *t,
                    x: mask.x / w,
                    y: mask.y / h,
                    w: mask.w / w,
                    h: mask.h / h,
                });
            }
            RedactionRegion {
                id: region_id(self.segment, RedactCategory::Face, keys[0].t, &keys[0]),
                segment: self.segment,
                category: RedactCategory::Face,
                start: keys[0].t,
                end: path.end.min(end),
                keys: simplify_keys(&keys, 0.5 / w, 0.5 / h),
            }
        })
    }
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
