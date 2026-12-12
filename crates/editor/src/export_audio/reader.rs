use cap_audio::{AudioChunk, AudioStream, AudioStreamError, ChunkRead};
use std::{
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
    },
    thread,
};

pub(super) enum TrackReader {
    Direct {
        stream: Box<AudioStream>,
        read_ahead: Option<Arc<AtomicBool>>,
    },
    Buffered(Box<ReadAhead>),
}

impl TrackReader {
    pub(super) fn new(stream: AudioStream) -> Self {
        Self::Direct {
            stream: Box::new(stream),
            read_ahead: None,
        }
    }

    pub(super) fn enable_read_ahead(&mut self, abort: Arc<AtomicBool>) {
        if let Self::Direct { read_ahead, .. } = self {
            *read_ahead = Some(abort);
        }
    }

    pub(super) fn channels(&self) -> u16 {
        match self {
            Self::Direct { stream, .. } => stream.channels(),
            Self::Buffered(reader) => reader.channels,
        }
    }

    pub(super) fn position(&self) -> u64 {
        match self {
            Self::Direct { stream, .. } => stream.position(),
            Self::Buffered(reader) => reader.position,
        }
    }

    pub(super) fn read_chunk(&mut self, wanted: usize) -> Result<ChunkRead, AudioStreamError> {
        if let Self::Direct { read_ahead, .. } = self
            && let Some(abort) = read_ahead.take()
        {
            self.start(abort);
        }
        match self {
            Self::Direct { stream, .. } => stream.read_chunk(wanted),
            Self::Buffered(reader) => reader.read_chunk(wanted),
        }
    }

    fn start(&mut self, abort: Arc<AtomicBool>) {
        let (send, receive) = flume::bounded::<Box<AudioStream>>(1);
        let (producer, chunks) = flume::bounded(1);
        let Ok(handle) = thread::Builder::new()
            .name("export-system-audio".into())
            .spawn(move || {
                let mut source = receive.recv().map_err(|_| AudioStreamError {
                    stage: "read-ahead",
                    detail: "System audio reader disconnected".into(),
                    next_sample: 0,
                })?;
                decode(&mut source, producer)
            })
        else {
            return;
        };
        let reader = ReadAhead {
            worker: Some(Worker { chunks, handle }),
            abort,
            current: None,
            position: self.position(),
            channels: self.channels(),
            failure: None,
        };
        let Self::Direct { stream, .. } = std::mem::replace(self, Self::Buffered(Box::new(reader)))
        else {
            unreachable!()
        };
        let _ = send.send(stream);
    }

    pub(super) fn validate_to_end(&mut self) -> Result<u64, AudioStreamError> {
        match self {
            Self::Direct { stream, .. } => stream.validate_to_end(),
            Self::Buffered(reader) => reader.finish(),
        }
    }
}

fn decode(
    source: &mut AudioStream,
    producer: flume::Sender<AudioChunk>,
) -> Result<u64, AudioStreamError> {
    while let ChunkRead::Chunk(chunk) = source.read_chunk(32_768)? {
        if producer.send(chunk).is_err() {
            return source.validate_to_end();
        }
    }
    Ok(source.position())
}

struct Worker {
    chunks: flume::Receiver<AudioChunk>,
    handle: thread::JoinHandle<Result<u64, AudioStreamError>>,
}

pub(super) struct ReadAhead {
    worker: Option<Worker>,
    abort: Arc<AtomicBool>,
    current: Option<AudioChunk>,
    position: u64,
    channels: u16,
    failure: Option<AudioStreamError>,
}

impl ReadAhead {
    fn read_chunk(&mut self, wanted: usize) -> Result<ChunkRead, AudioStreamError> {
        if self.current.is_none()
            && let Some(worker) = &self.worker
        {
            self.current = worker.chunks.recv().ok();
        }
        let Some(block) = &self.current else {
            return Ok(ChunkRead::Eof {
                next_sample: self.finish()?,
            });
        };
        let channels = usize::from(self.channels);
        let start = (self.position - block.source_start_sample) as usize * channels;
        let end = (start + wanted * channels).min(block.samples.len());
        let chunk = AudioChunk {
            source_start_sample: self.position,
            channels: self.channels,
            samples: block.samples[start..end].to_vec(),
        };
        self.position += ((end - start) / channels) as u64;
        if end == block.samples.len() {
            self.current = None;
        }
        Ok(ChunkRead::Chunk(chunk))
    }

    fn finish(&mut self) -> Result<u64, AudioStreamError> {
        if let Some(error) = &self.failure {
            return Err(error.clone());
        }
        if let Some(worker) = self.worker.take() {
            drop(worker.chunks);
            self.current = None;
            let result = match worker.handle.join() {
                Ok(result) => result,
                Err(_) => Err(AudioStreamError {
                    stage: "read-ahead",
                    detail: "System audio reader panicked".into(),
                    next_sample: self.position,
                }),
            };
            match result {
                Ok(end) => self.position = end,
                Err(error) => {
                    self.position = error.next_sample;
                    self.failure = Some(error.clone());
                    return Err(error);
                }
            }
        }
        Ok(self.position)
    }
}

impl Drop for ReadAhead {
    fn drop(&mut self) {
        if self.worker.is_some() {
            self.abort.store(true, Ordering::Relaxed);
            let _ = self.finish();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::export_audio::tests::write_wav;

    #[test]
    fn read_ahead_returns_partial_blocks_before_stable_eof() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("system.wav");
        write_wav(&path, 65_549, 2);
        let full = cap_audio::AudioData::from_file(&path).unwrap();
        let user = Arc::new(AtomicBool::new(false));
        let abort = Arc::new(AtomicBool::new(false));
        let mut reader = TrackReader::new(
            AudioStream::open_with_abort(&path, user.clone(), abort.clone()).unwrap(),
        );
        reader.enable_read_ahead(abort.clone());
        let mut output = Vec::new();
        while let ChunkRead::Chunk(chunk) = reader.read_chunk(1_600).unwrap() {
            assert_eq!(chunk.source_start_sample, (output.len() / 2) as u64);
            output.extend(chunk.samples);
            assert_eq!(reader.position(), (output.len() / 2) as u64);
        }
        assert_eq!(output, full.samples());
        assert_eq!(reader.validate_to_end().unwrap(), 65_549);
        assert!(matches!(
            reader.read_chunk(1).unwrap(),
            ChunkRead::Eof {
                next_sample: 65_549
            }
        ));
        assert!(!abort.load(Ordering::Relaxed));
        assert!(!user.load(Ordering::Relaxed));
    }

    #[test]
    fn short_edits_report_late_system_audio_errors() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("system.wav");
        write_wav(&path, 240_013, 2);
        std::fs::OpenOptions::new()
            .write(true)
            .open(&path)
            .unwrap()
            .set_len(44 + 4 * 196_608 + 3)
            .unwrap();
        let user = Arc::new(AtomicBool::new(false));
        let abort = Arc::new(AtomicBool::new(false));
        let open = || AudioStream::open_with_abort(&path, user.clone(), abort.clone()).unwrap();
        let expected = open().validate_to_end().unwrap_err();
        assert!(expected.next_sample > 100_000);
        let mut reader = TrackReader::new(open());
        reader.enable_read_ahead(abort.clone());
        assert!(matches!(
            reader.read_chunk(1_600).unwrap(),
            ChunkRead::Chunk(_)
        ));
        assert_eq!(reader.position(), 1_600);
        assert_eq!(reader.validate_to_end().unwrap_err(), expected);
        assert_eq!(reader.position(), expected.next_sample);
        assert_eq!(reader.read_chunk(1).unwrap_err(), expected);
    }

    #[test]
    fn abandoning_a_full_queue_releases_the_source_without_setting_user_cancel() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("system.wav");
        write_wav(&path, 240_013, 2);
        let user = Arc::new(AtomicBool::new(false));
        let abort = Arc::new(AtomicBool::new(false));
        let mut stream = AudioStream::open_with_abort(&path, user.clone(), abort.clone()).unwrap();
        let (producer, chunks) = flume::bounded(1);
        let ChunkRead::Chunk(first) = stream.read_chunk(32_768).unwrap() else {
            panic!("expected system audio");
        };
        producer.send(first).unwrap();
        let handle = thread::spawn(move || decode(&mut stream, producer));
        let reader = ReadAhead {
            worker: Some(Worker { chunks, handle }),
            abort: abort.clone(),
            current: None,
            position: 0,
            channels: 2,
            failure: None,
        };
        drop(reader);
        assert!(abort.load(Ordering::Relaxed));
        assert!(!user.load(Ordering::Relaxed));
        assert_eq!(Arc::strong_count(&user), 1);
    }
}
