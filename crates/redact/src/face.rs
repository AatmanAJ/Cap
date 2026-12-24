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
    motion::ChangeMap,
};

#[derive(Deserialize)]
struct Thresholds {
    score_threshold: f32,
    nms_threshold: f32,
}

const MISS_SECONDS: f64 = 0.25;
const TILE: f32 = 1216.;
const MARGIN: f32 = 16.;
const COARSE_STEP: f32 = 4.;
const COARSE_FACE: f32 = 192.;
const SMALL_FACE: f32 = 32.;
const PATCH: f32 = 96.;

pub(crate) struct Tracks {
    segment: u32,
    to_track: f32,
    live: Vec<Track>,
    /// Faces that scrolled off the screen, kept in step with those still on it:
    /// one coming back is hidden before enough of it shows to be detected.
    away: Vec<Rect>,
    closed: Vec<RedactionRegion>,
}

struct Track {
    rect: Rect,
    missing_since: Option<f64>,
    region: RedactionRegion,
}

impl Tracks {
    pub fn new(segment: u32, to_track: f32) -> Self {
        Self {
            segment,
            to_track,
            live: Vec::new(),
            away: Vec::new(),
            closed: Vec::new(),
        }
    }

    /// `rois` with every face they touch made whole: half a face detects as a
    /// smaller one.
    pub fn whole_faces(&self, rois: &[Rect], changed: &ChangeMap, image: &RgbImage) -> Vec<Rect> {
        let touched = self
            .live
            .iter()
            .map(|track| track.rect)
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
        previous: Option<&GrayImage>,
        current: &GrayImage,
        changed: &ChangeMap,
        mut found: Vec<Rect>,
    ) {
        let (w, h) = (current.width as f32, current.height as f32);
        let mask = |r: Rect| {
            r.expand(r.w * 0.38, r.h * 0.39)
                .translate(0., -r.h * 0.09)
                .clamp_to(current.width, current.height)
        };
        let key = |t: f64, m: Rect| RedactionKey {
            t,
            x: m.x / w,
            y: m.y / h,
            w: m.w / w,
            h: m.h / h,
        };
        let shown = |r: Rect| r.clamp_to(current.width, current.height).area() > 0.;
        let whole = |r: Rect| r.x >= 0. && r.y >= 0. && r.right() <= w && r.bottom() <= h;
        let step = |track: &Track, hint| {
            if track.missing_since.is_some() {
                None
            } else if !changed.intersects(track.rect.scale(self.to_track)) {
                Some((0., 0.))
            } else {
                motion(previous?, current, track.rect, hint)
            }
        };
        let mut moves = self
            .live
            .iter()
            .filter(|track| whole(track.rect))
            .filter_map(|track| Some((track.rect, step(track, None)?)))
            .collect::<Vec<_>>();
        let shared = moves
            .iter()
            .filter(|a| moves.iter().filter(|b| a.1 == b.1).count() > 1)
            .copied()
            .collect::<Vec<_>>();
        if !shared.is_empty() {
            moves = shared;
        }
        let nearest = |to: Rect| {
            let away = |r: Rect| (r.x - to.x).abs() + (r.y - to.y).abs();
            moves
                .iter()
                .min_by(|a, b| away(a.0).total_cmp(&away(b.0)))
                .copied()
        };
        let away = std::mem::take(&mut self.away);
        let mut live = Vec::with_capacity(self.live.len());
        for mut track in std::mem::take(&mut self.live) {
            let rect = track.rect;
            let moved = match nearest(rect) {
                Some((own, moved)) if own == rect => Some(moved),
                other => step(&track, other.map(|(_, moved)| moved)),
            };
            let predicted = moved.map_or(rect, |(x, y)| rect.translate(x, y));
            let best = found
                .iter()
                .enumerate()
                .map(|(i, face)| (i, predicted.iou(face)))
                .filter(|(_, iou)| *iou > 0.25)
                .max_by(|a, b| a.1.total_cmp(&b.1))
                .map(|(i, _)| found.swap_remove(i));
            let next = match best {
                Some(face) if moved.is_none() || whole(predicted) => face,
                Some(face) => predicted.union(&face),
                None => predicted,
            };
            let left = !shown(next);
            if best.is_some() || moved.is_some() {
                track.missing_since = None;
            }
            if left
                || (best.is_none()
                    && moved.is_none()
                    && time - *track.missing_since.get_or_insert(time) > MISS_SECONDS)
            {
                track.region.end = time;
                self.closed.push(track.region);
                if left {
                    self.away.push(next);
                }
                continue;
            }
            if next != rect {
                let keys = &mut track.region.keys;
                if let Some(&last) = keys.last()
                    && time - 1e-4 > last.t
                {
                    keys.push(RedactionKey {
                        t: time - 1e-4,
                        ..last
                    });
                }
                keys.push(key(time, mask(next)));
                track.rect = next;
            }
            live.push(track);
        }
        for rect in away {
            let Some((_, (x, y))) = nearest(rect) else {
                continue;
            };
            let rect = rect.translate(x, y);
            if !shown(rect) {
                if rect.x.abs() < 2. * w && rect.y.abs() < 2. * h {
                    self.away.push(rect);
                }
            } else if !found.iter().any(|face| face.iou(&rect) > 0.25) {
                found.push(rect);
            }
        }
        found.sort_by(|a, b| b.area().total_cmp(&a.area()));
        for face in found {
            let rect = mask(face);
            if live
                .iter()
                .any(|track| mask(track.rect).intersection(&rect) >= 0.99 * rect.area())
            {
                continue;
            }
            let mut keys = vec![key(time, rect)];
            let near = face.expand(face.w * 0.6, face.h * 0.6);
            let entry = near.clamp_to(current.width, current.height);
            if previous.is_some() && near != entry {
                let entry = entry.union(&rect);
                keys.insert(0, key(time - 1e-4, entry));
                keys.insert(0, key((time - MISS_SECONDS).max(0.), entry));
            }
            live.push(Track {
                rect: face,
                missing_since: None,
                region: RedactionRegion {
                    id: region_id(self.segment, RedactCategory::Face, time, &key(time, rect)),
                    segment: self.segment,
                    category: RedactCategory::Face,
                    start: keys[0].t,
                    end: time,
                    keys,
                },
            });
        }
        self.live = live;
    }

    pub fn regions(&self, end: f64, w: f32, h: f32) -> impl Iterator<Item = RedactionRegion> + '_ {
        self.closed
            .iter()
            .cloned()
            .chain(self.live.iter().map(move |track| RedactionRegion {
                end,
                ..track.region.clone()
            }))
            .map(move |mut region| {
                region.keys = simplify_keys(&region.keys, 0.5 / w, 0.5 / h);
                region
            })
    }
}

/// How far the content of `rect` moved, down, up or sideways. `hint` is the
/// move of a face nearby, which holds for one that is leaving the screen.
fn motion(
    last: &GrayImage,
    now: &GrayImage,
    rect: Rect,
    hint: Option<(f32, f32)>,
) -> Option<(f32, f32)> {
    const SAME: u32 = 8;
    const ALIKE: u32 = 144;
    let (w, h) = (now.width as i32, now.height as i32);
    let seen = rect.clamp_to(now.width, now.height);
    let step = (seen.w.min(seen.h) / 12.).max(1.) as usize;
    let points = (seen.y as i32..seen.bottom() as i32)
        .step_by(step)
        .flat_map(|y| {
            (seen.x as i32..seen.right() as i32)
                .step_by(step)
                .map(move |x| (x, y))
        })
        .map(|(x, y)| (x, y, last.get(x, y)))
        .collect::<Vec<_>>();
    let error = |dx: i32, dy: i32| {
        let (mut sum, mut count) = (0, 0);
        for &(x, y, value) in &points {
            let (x, y) = (x + dx, y + dy);
            if (0..w).contains(&x) && (0..h).contains(&y) {
                sum += u32::from(now.data[(y * w + x) as usize].abs_diff(value));
                count += 1;
            }
        }
        (count > 0 && count * 4 >= points.len() as u32).then(|| sum * 16 / count)
    };
    let mut best = (error(0, 0)?, (0, 0));
    if best.0 > SAME
        && let Some((x, y)) = hint
        && error(x as i32, y as i32).is_none_or(|error| error <= ALIKE)
    {
        return hint;
    }
    for d in 1..=(h / 6).min(320) {
        if best.0 <= SAME {
            break;
        }
        for shift in [(0, d), (0, -d), (d, 0), (-d, 0)] {
            if let Some(error) = error(shift.0, shift.1)
                && error < best.0
            {
                best = (error, shift);
            }
        }
    }
    (best.0 <= ALIKE).then_some((best.1.0 as f32, best.1.1 as f32))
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
}

impl Detector {
    pub fn load() -> anyhow::Result<Self> {
        let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("assets");
        let thresholds: Thresholds =
            serde_json::from_slice(&std::fs::read(dir.join("face-detector.json"))?)?;
        ensure!(
            (0.0..=1.0).contains(&thresholds.nms_threshold)
                && thresholds.score_threshold > 0.0
                && thresholds.score_threshold <= 1.0,
            "invalid face detector thresholds"
        );
        cap_camera_effects::initialize_onnx_runtime()?;
        Ok(Self {
            session: crate::model::session(&dir.join("face-detector.onnx"), 2, true)?,
            thresholds,
            input: Vec::new(),
        })
    }

    pub fn detect(&mut self, rgb: &RgbImage, rois: &[Rect]) -> anyhow::Result<Vec<Rect>> {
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
                if patches.len() as f32 >= roi.area() / 250_000. {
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

    #[test]
    fn a_partial_detection_inside_a_full_mask_does_not_need_a_second_exclusion() {
        let mut tracks = Tracks::new(0, 1.);
        let frame = frame(100);
        let changed = ChangeMap::full(128, 256);
        let face = Rect::new(30., 65., 70., 95.);
        let partial = Rect::new(52., 105., 22., 26.);
        tracks.update(0., None, &frame, &changed, vec![partial, face]);
        tracks.update(0.1, Some(&frame), &frame, &changed, vec![face, partial]);
        assert_eq!(tracks.regions(0.2, 128., 256.).count(), 1);
    }

    #[test]
    fn a_scrolling_face_stays_covered_between_detections() {
        let mut tracks = Tracks::new(0, 1.);
        let changed = ChangeMap::full(128, 256);
        let face = Rect::new(40., 100., 24., 24.);
        tracks.update(0., None, &frame(100), &changed, vec![face]);
        tracks.update(0.1, Some(&frame(100)), &frame(67), &changed, vec![]);
        tracks.update(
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
    fn an_edge_mask_reaches_back_to_entry_and_follows_a_reversal() {
        let mut tracks = Tracks::new(0, 1.);
        let changed = ChangeMap::full(128, 256);
        tracks.update(
            0.2,
            Some(&frame(0)),
            &frame(12),
            &changed,
            vec![Rect::new(40., 12., 24., 24.)],
        );
        tracks.update(0.3, Some(&frame(12)), &frame(50), &changed, vec![]);
        tracks.update(0.4, Some(&frame(50)), &frame(12), &changed, vec![]);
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
        tracks.update(0., None, &frame(100), &changed, vec![face]);
        tracks.update(0.1, Some(&frame(100)), &blank, &changed, vec![]);
        tracks.update(0.3, Some(&blank), &frame(100), &changed, vec![face]);
        tracks.update(0.4, Some(&frame(100)), &blank, &changed, vec![]);
        tracks.update(0.7, Some(&blank), &blank, &ChangeMap::new(128, 256), vec![]);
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
        tracks.update(0., None, &page(0), &changed, found.to_vec());
        for (i, tops) in [0, 30, 70, 90, 60, 52].windows(2).enumerate() {
            let time = (i + 1) as f64 * 0.1;
            let (last, now) = (page(tops[0]), page(tops[1]));
            tracks.update(time, Some(&last), &now, &changed, vec![]);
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
