use super::H264Encoder;
use ffmpeg::{
    format::Pixel,
    frame::Video,
    software::scaling::{Context, flag::Flags},
};

const BANDS: usize = 10;
const BORDER: usize = 8;

pub(super) struct ScreenBands {
    previous: Option<Video>,
    scratch: std::cell::OnceCell<Option<Scratch>>,
}

struct Scratch {
    input: Video,
    output: Video,
    scaler: Context,
}

impl ScreenBands {
    pub(super) fn new(encoder: &H264Encoder) -> Option<Self> {
        let width = encoder.output_width;
        let height = encoder.output_height;
        if encoder.input_format != Pixel::BGRZ
            || encoder.output_format != Pixel::YUV420P
            || width < 640
            || height < 360
            || !width.is_multiple_of(64)
            || !height.is_multiple_of(2 * BANDS as u32)
            || encoder.input_width != width / 2 * 3
            || encoder.input_height != height / 2 * 3
            || encoder.codec_name() != "libx264"
        {
            return None;
        }
        Some(Self {
            previous: None,
            scratch: Default::default(),
        })
    }

    pub(super) fn convert(
        &mut self,
        frame: Video,
        dst: &mut Video,
        full: &mut Context,
    ) -> Result<(), ffmpeg::Error> {
        let previous = self.previous.take();
        if frame.format() != full.input().format
            || frame.width() != full.input().width
            || frame.height() != full.input().height
            || frame.planes() != 1
            || frame.stride(0) != frame.width() as usize * 4
        {
            return full.run(&frame, dst);
        }
        let Some(previous) = previous else {
            full.run(&frame, dst)?;
            self.previous = Some(frame);
            return Ok(());
        };
        let band_height = dst.height() as usize / BANDS;
        let rows = band_height + 2 * BORDER;
        let last_start = dst.height() as usize - rows;
        let bytes = rows * 3 / 2 * frame.stride(0);
        let start = |band: usize| (band * band_height).saturating_sub(BORDER).min(last_start);
        let source = |band: usize| {
            let first = start(band) * 3 / 2 * frame.stride(0);
            first..first + bytes
        };
        let mut dirty = [0; BANDS / 2];
        let mut count = 0;
        for i in 0..BANDS {
            if previous.data(0)[source(i)] != frame.data(0)[source(i)] {
                dirty[count] = i;
                count += 1;
                if count == dirty.len() {
                    full.run(&frame, dst)?;
                    self.previous = Some(frame);
                    return Ok(());
                }
            }
        }
        if count > 0 {
            self.scratch
                .get_or_init(|| Scratch::new(&frame, dst, rows as u32));
            let Some(Some(scratch)) = self.scratch.get_mut() else {
                return full.run(&frame, dst);
            };
            for &i in &dirty[..count] {
                scratch
                    .input
                    .data_mut(0)
                    .copy_from_slice(&frame.data(0)[source(i)]);
                scratch.scaler.run(&scratch.input, &mut scratch.output)?;
                for plane in 0..3 {
                    let shift = usize::from(plane != 0);
                    let stride = dst.stride(plane);
                    let from = ((i * band_height - start(i)) >> shift) * stride;
                    let len = (band_height >> shift) * stride;
                    dst.data_mut(plane)[i * len..(i + 1) * len]
                        .copy_from_slice(&scratch.output.data(plane)[from..from + len]);
                }
            }
        }
        self.previous = Some(frame);
        Ok(())
    }
}

impl Scratch {
    fn new(frame: &Video, dst: &Video, rows: u32) -> Option<Self> {
        let input = Video::new(Pixel::BGRZ, frame.width(), rows * 3 / 2);
        let output = Video::new(Pixel::YUV420P, dst.width(), rows);
        if input.planes() != 1
            || output.planes() != 3
            || dst.planes() != 3
            || input.stride(0) != frame.stride(0)
            || (0..3).any(|plane| dst.stride(plane) != output.stride(plane))
        {
            return None;
        }
        let mut scaler = Context::get(
            input.format(),
            input.width(),
            input.height(),
            output.format(),
            output.width(),
            output.height(),
            Flags::BICUBIC,
        )
        .ok()?;
        super::configure_rgb_converter(&mut scaler, input.format(), output.format()).ok()?;
        Some(Self {
            input,
            output,
            scaler,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use cap_media_info::VideoInfo;

    fn encoder(width: u32, height: u32) -> H264Encoder {
        ffmpeg::init().unwrap();
        let source = VideoInfo::from_raw_ffmpeg(Pixel::BGRZ, width / 2 * 3, height / 2 * 3, 30);
        H264Encoder::builder(source)
            .with_output_size(width, height)
            .unwrap()
            .build_software_detached()
            .unwrap()
    }

    #[test]
    fn moving_edges_and_full_refreshes_match_whole_frame_bicubic() {
        for (width, height) in [(1280, 720), (1920, 1080), (1280, 800)] {
            let mut encoder = encoder(width, height);
            let mut bands = ScreenBands::new(&encoder).unwrap();
            let full = encoder.converter.as_mut().unwrap();
            let mut src = Video::new(Pixel::BGRZ, width / 2 * 3, height / 2 * 3);
            let mut actual = Video::new(Pixel::YUV420P, width, height);
            let mut expected = Video::new(Pixel::YUV420P, width, height);
            let stride = src.stride(0);
            let rows = src.height() as usize;
            for (i, byte) in src.data_mut(0).iter_mut().enumerate() {
                *byte = (i as u32).wrapping_mul(2654435761).rotate_right(11) as u8;
            }
            for boundary in 0..=BANDS {
                let y = (boundary * rows / BANDS).min(rows - 1);
                for line in [y.saturating_sub(1), y] {
                    for byte in &mut src.data_mut(0)[line * stride..(line + 1) * stride] {
                        *byte ^= 255;
                    }
                    full.run(&src, &mut expected).unwrap();
                    bands.convert(src.clone(), &mut actual, full).unwrap();
                    for plane in 0..3 {
                        assert!(
                            actual.data(plane) == expected.data(plane),
                            "{width}x{height}, row {line}, plane {plane}"
                        );
                    }
                }
            }
            src.data_mut(0).fill(0);
            for _ in 0..2 {
                full.run(&src, &mut expected).unwrap();
                bands.convert(src.clone(), &mut actual, full).unwrap();
                for plane in 0..3 {
                    assert!(actual.data(plane) == expected.data(plane));
                }
            }
        }
    }
}
