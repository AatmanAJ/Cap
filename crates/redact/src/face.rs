use anyhow::{Context, ensure};
use cap_project::{
    RedactCategory,
    redaction::{RedactionKey, RedactionRegion},
};
use ort::{session::Session, value::TensorRef};
use serde::Deserialize;

use crate::{
    analyze::{region_id, simplify_keys},
    image::{GrayImage, Rect, RgbImage},
    motion::{ChangeMap, mean_difference},
};

#[derive(Deserialize)]
struct Thresholds {
    score_threshold: f32,
    nms_threshold: f32,
}

const MISS_SECONDS: f64 = 0.25;

pub(crate) struct Tracks {
    segment: u32,
    to_track: f32,
    live: Vec<Track>,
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
            closed: Vec::new(),
        }
    }

    pub fn update(
        &mut self,
        time: f64,
        previous: Option<&GrayImage>,
        current: &GrayImage,
        changed: &ChangeMap,
        mut found: Vec<Rect>,
    ) {
        let w = current.width as f32;
        let h = current.height as f32;
        let key = |r: Rect| {
            let mut mask = r
                .expand(r.w * 0.38, r.h * 0.34)
                .translate(0., -r.h * 0.14)
                .clamp_to(current.width, current.height);
            if mask.y < r.h * 0.6 {
                mask.h += mask.y;
                mask.y = 0.;
            }
            if h - mask.bottom() < r.h * 0.6 {
                mask.h = h - mask.y;
            }
            RedactionKey {
                t: time,
                x: mask.x / w,
                y: mask.y / h,
                w: mask.w / w,
                h: mask.h / h,
            }
        };
        let mut live = Vec::with_capacity(self.live.len());
        for mut track in self.live.drain(..) {
            let touched = changed.intersects(track.rect.scale(self.to_track));
            let movement = previous
                .filter(|_| touched && track.missing_since.is_none())
                .and_then(|last| scroll(last, current, track.rect));
            let predicted = track.rect.translate(0., movement.unwrap_or(0) as f32);
            let best = found
                .iter()
                .enumerate()
                .map(|(i, r)| (i, predicted.iou(r)))
                .filter(|(_, iou)| *iou > 0.25)
                .max_by(|a, b| a.1.total_cmp(&b.1));
            let next = if let Some((i, _)) = best {
                track.missing_since = None;
                found.swap_remove(i)
            } else if movement.is_some() || !touched {
                predicted
            } else {
                track.missing_since.get_or_insert(time);
                track.rect
            };
            if track.missing_since.is_some_and(|t| time - t > MISS_SECONDS) {
                track.region.end = time;
                self.closed.push(track.region);
                continue;
            }
            if next != track.rect {
                let keys = &mut track.region.keys;
                if let Some(&last) = keys.last()
                    && time - 1e-4 > last.t
                {
                    keys.push(RedactionKey {
                        t: time - 1e-4,
                        ..last
                    });
                }
                keys.push(key(next));
                track.rect = next;
            }
            live.push(track);
        }
        found.sort_by(|a, b| b.area().total_cmp(&a.area()));
        for rect in found {
            let first = key(rect);
            if live.iter().any(|track| {
                let outer = key(track.rect);
                outer.x <= first.x
                    && outer.y <= first.y
                    && outer.x + outer.w >= first.x + first.w
                    && outer.y + outer.h >= first.y + first.h
            }) {
                continue;
            }
            let start = if first.y == 0. || first.y + first.h >= 1. - f32::EPSILON {
                (time - MISS_SECONDS).max(0.)
            } else {
                time
            };
            live.push(Track {
                rect,
                missing_since: None,
                region: RedactionRegion {
                    id: region_id(self.segment, RedactCategory::Face, time, &first),
                    segment: self.segment,
                    category: RedactCategory::Face,
                    start,
                    end: time,
                    keys: vec![first],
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
            .map(move |mut r| {
                r.keys = simplify_keys(&r.keys, 0.5 / w, 0.5 / h);
                for key in &mut r.keys {
                    let mask = Rect::new(key.x, key.y, key.w, key.h).clamp_to(1, 1);
                    (key.x, key.y, key.w, key.h) = (mask.x, mask.y, mask.w, mask.h);
                }
                r
            })
    }
}

fn scroll(last: &GrayImage, now: &GrayImage, rect: Rect) -> Option<i32> {
    let x = (rect.x + rect.w * 0.5) as usize;
    let y = (rect.y + rect.h * 0.5) as i32;
    let radius = (rect.w.min(rect.h) * 0.35).clamp(2., 9.) as i32;
    let x0 = x.saturating_sub(radius as usize);
    let x1 = (x + radius as usize).min(now.width as usize);
    let difference = |dy: i32| {
        let top = y + dy - radius;
        let bottom = y + dy + radius;
        if top < 0 || bottom > now.height as i32 {
            return u32::MAX;
        }
        mean_difference(last, now, (x0, top as usize, x1, bottom as usize), (0, dy))
    };
    if difference(0) <= 4 {
        return Some(0);
    }
    let reach = (now.height / 6).min(320) as i32;
    let (error, shift) = (-reach..=reach).map(|dy| (difference(dy), dy)).min()?;
    (error <= 9).then_some(shift)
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
        let mut candidates = Vec::new();
        for roi in rois {
            let x0 = roi.x.floor() as usize;
            let y0 = roi.y.floor() as usize;
            let x1 = (roi.right().ceil() as usize).min(rgb.width as usize);
            let y1 = (roi.bottom().ceil() as usize).min(rgb.height as usize);
            for y in (y0..y1.saturating_sub(192).max(y0 + 1)).step_by(832) {
                for x in (x0..x1.saturating_sub(192).max(x0 + 1)).step_by(832) {
                    let crop = Rect::new(
                        x as f32,
                        y as f32,
                        (x1 - x).min(1024) as f32,
                        (y1 - y).min(1024) as f32,
                    );
                    self.detect_crop(rgb, crop, 1., &mut candidates)?;
                }
            }
            if roi.w.min(roi.h) >= 240.0 {
                self.detect_crop(rgb, *roi, 3., &mut candidates)?;
            }
        }
        candidates.sort_by(|a, b| b.0.total_cmp(&a.0));
        let mut kept: Vec<Rect> = Vec::new();
        for (_, rect) in candidates {
            if !kept
                .iter()
                .any(|other| other.iou(&rect) > self.thresholds.nms_threshold)
            {
                kept.push(rect);
            }
        }
        Ok(kept)
    }

    fn detect_crop(
        &mut self,
        rgb: &RgbImage,
        crop: Rect,
        step: f32,
        candidates: &mut Vec<(f32, Rect)>,
    ) -> anyhow::Result<()> {
        let cols = (crop.w / step).ceil() as usize;
        let rows = (crop.h / step).ceil() as usize;
        let width = cols.next_multiple_of(32);
        let height = rows.next_multiple_of(32);
        let plane = width * height;
        self.input.clear();
        self.input.resize(3 * plane, 0.);
        if step < 1. {
            rgb.resize_into_planes(crop, cols, rows, width, plane, &mut self.input, |_, v| v);
            let (red, rest) = self.input.split_at_mut(plane);
            red.swap_with_slice(&mut rest[plane..]);
        } else {
            let (blue, rest) = self.input.split_at_mut(plane);
            let (green, red) = rest.split_at_mut(plane);
            for y in 0..rows {
                let offset = ((crop.y as usize + y * step as usize) * rgb.width as usize
                    + crop.x as usize)
                    * 3;
                let row = &rgb.data[offset..offset + crop.w as usize * 3];
                for (x, pixel) in row.chunks_exact(3).step_by(step as usize).enumerate() {
                    let i = y * width + x;
                    blue[i] = f32::from(pixel[2]);
                    green[i] = f32::from(pixel[1]);
                    red[i] = f32::from(pixel[0]);
                }
            }
        }
        let mut small = Vec::new();
        let input = TensorRef::from_array_view(([1usize, 3, height, width], &*self.input))?;
        let outputs = self.session.run(ort::inputs!["input" => input])?;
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
            let cls = head("cls", 1)?;
            let obj = head("obj", 1)?;
            let boxes = head("bbox", 4)?;
            let scale = stride as f32 * step;
            for (i, (&class, &object)) in cls.iter().zip(obj).enumerate() {
                let score = (class.clamp(0., 1.) * object.clamp(0., 1.)).sqrt();
                let accepted = score >= self.thresholds.score_threshold;
                let refine = step == 1. && stride == 8 && class >= self.thresholds.score_threshold;
                if !(accepted || refine) {
                    continue;
                }
                let b = &boxes[i * 4..];
                let cx = ((i % grid) as f32 + b[0]) * scale + crop.x;
                let cy = ((i / grid) as f32 + b[1]) * scale + crop.y;
                let w = b[2].exp() * scale;
                let h = b[3].exp() * scale;
                let rect =
                    Rect::new(cx - w * 0.5, cy - h * 0.5, w, h).clamp_to(rgb.width, rgb.height);
                if cx < crop.right() && cy < crop.bottom() && rect.area() > 0.0 {
                    if accepted {
                        candidates.push((score, rect));
                    } else if w.max(h) <= 32. {
                        small.push((score, rect));
                    }
                }
            }
        }
        drop(outputs);
        if !small.is_empty() {
            small.sort_unstable_by(|a, b| b.0.total_cmp(&a.0));
            let mut patches = Vec::<Rect>::new();
            for (_, rect) in small {
                if patches.iter().any(|p| p.intersection(&rect) > 0.)
                    || candidates
                        .iter()
                        .any(|(_, r)| r.intersection(&rect) > 0.5 * rect.area())
                {
                    continue;
                }
                let x = (rect.x + rect.w * 0.5 - 32.).floor().max(crop.x);
                let y = (rect.y + rect.h * 0.5 - 32.).floor().max(crop.y);
                let patch = Rect::new(
                    x,
                    y,
                    (crop.right() - x).min(64.),
                    (crop.bottom() - y).min(64.),
                );
                if patch.area() > 0. {
                    patches.push(patch);
                }
                if patches.len() >= (plane.div_ceil(128 * 1024)) {
                    break;
                }
            }
            for patch in patches {
                self.detect_crop(rgb, patch, 0.5, candidates)?;
            }
        }
        Ok(())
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
        assert_eq!(regions[0].rect_at(0.1).unwrap().y, 0.);
        let middle = regions[0].rect_at(0.3).unwrap();
        assert!(middle.y * 256. > 30. && (middle.y + middle.h) * 256. >= 74.);
        assert_eq!(regions[0].rect_at(0.4).unwrap().y, 0.);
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
}
