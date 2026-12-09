//! H.264 for the engine's MP4 loader (`video_loader`), on the system's
//! MediaCodec: the device's own decoder for `video/avc`, hardware or
//! software, so no decoder is bundled with the app.
//!
//! The engine still reads and checks the container itself (`mp4_guard`,
//! the sample walk, the size and frame caps); only the H.264 units reach
//! MediaCodec. Its pictures come out through an `ImageReader` in
//! `YUV_420_888`, the one layout every device gives, rather than the
//! codec's own buffers, whose layouts are each vendor's.
//!
//! MediaCodec decodes in the system's media process on most devices, which
//! keeps a malformed stream away from the app's memory there — but that is
//! the device's arrangement, not a promise, and this code does not rely on
//! it: every picture is checked against its size before it is read.
//!
//! Decoding runs on the thread that loads the asset, synchronously, and
//! never longer than [`MAX_DECODE`]; a codec that takes no input and gives
//! no picture for [`STALL`] — as one fed a damaged stream can — fails the
//! load at once rather than holding the engine until then.

use anima_engine::animation::video_loader::{H264Decoder, Picture, Unit};
use anima_engine::error::{AnimaError, Result};
use ndk::media::image_reader::{AcquireResult, Image, ImageFormat, ImageReader};
use ndk::media::media_codec::{
    DequeuedInputBufferResult, DequeuedOutputBufferInfoResult, MediaCodec, MediaCodecDirection,
};
use ndk::media::media_format::MediaFormat;
use ndk::native_window::NativeWindow;
use std::time::{Duration, Instant};

const MIME: &str = "video/avc";
/// `MediaCodec.BUFFER_FLAG_CODEC_CONFIG`.
const FLAG_CODEC_CONFIG: u32 = 2;
/// `MediaCodec.BUFFER_FLAG_END_OF_STREAM`.
const FLAG_END_OF_STREAM: u32 = 4;
/// How long one look at the codec's queues waits.
const STEP: Duration = Duration::from_millis(5);
/// How long a picture the codec rendered may take to reach the reader.
const PICTURE_WAIT: Duration = Duration::from_millis(500);
/// The longest a whole video may take to decode.
const MAX_DECODE: Duration = Duration::from_secs(60);
/// The longest the codec may neither take a unit nor give a picture.
const STALL: Duration = Duration::from_secs(2);
/// Rendered pictures in a row that may never reach the reader.
const MAX_MISSING: u32 = 3;
/// The pictures the reader holds at once: one is read at a time.
const READER_IMAGES: i32 = 2;

/// A MediaCodec decoder for a `width`×`height` stream, for
/// `video_loader::set_decoder`.
pub fn new_decoder(width: u32, height: u32) -> Result<Box<dyn H264Decoder>> {
    if width == 0 || height == 0 {
        return Err(failed("the video does not say its size"));
    }
    let (w, h) = (width as i32, height as i32);
    let reader = ImageReader::new(w, h, ImageFormat::YUV_420_888, READER_IMAGES)
        .map_err(|e| failed(format!("no picture reader: {e}")))?;
    let window = reader
        .window()
        .map_err(|e| failed(format!("no picture reader: {e}")))?;
    let codec = MediaCodec::from_decoder_type(MIME)
        .ok_or_else(|| failed("this device has no H.264 decoder"))?;
    let mut format = MediaFormat::new();
    format.set_str("mime", MIME);
    format.set_i32("width", w);
    format.set_i32("height", h);
    // Room for any unit a picture this size can take, past which a unit is
    // refused rather than cut.
    let raw = (width as usize * height as usize * 3 / 2).max(64 * 1024);
    format.set_i32("max-input-size", raw.min(i32::MAX as usize) as i32);
    codec
        .configure(&format, Some(&window), MediaCodecDirection::Decoder)
        .map_err(|e| failed(format!("the H.264 decoder refused the video: {e}")))?;
    codec
        .start()
        .map_err(|e| failed(format!("the H.264 decoder did not start: {e}")))?;
    Ok(Box::new(Decoder {
        codec,
        _window: window,
        reader,
        started: Instant::now(),
        moved: Instant::now(),
        missing: 0,
        ended: false,
        shown_us: None,
    }))
}

/// The codec renders into the reader's window: it goes first.
struct Decoder {
    codec: MediaCodec,
    _window: NativeWindow,
    reader: ImageReader,
    started: Instant,
    /// When the codec last took a unit or gave a picture.
    moved: Instant,
    /// Rendered pictures in a row that never reached the reader.
    missing: u32,
    ended: bool,
    /// The last picture's presentation time, to notice a codec that hands
    /// pictures out of order (the frames would then play shuffled).
    shown_us: Option<i64>,
}

type Sink<'a> = &'a mut dyn FnMut(&Picture<'_>) -> Result<()>;

impl H264Decoder for Decoder {
    fn decode(&mut self, unit: Unit<'_>, picture: Sink<'_>) -> Result<()> {
        let flags = if unit.config { FLAG_CODEC_CONFIG } else { 0 };
        self.queue(unit.annex_b, unit.time_us.max(0) as u64, flags, picture)?;
        self.drain(Duration::ZERO, picture)
    }

    fn finish(&mut self, picture: Sink<'_>) -> Result<()> {
        self.queue(&[], 0, FLAG_END_OF_STREAM, picture)?;
        while !self.ended {
            self.check_time()?;
            self.drain(STEP, picture)?;
        }
        Ok(())
    }
}

impl Decoder {
    /// Hand the codec `data`, taking its pictures meanwhile: a codec with
    /// no free input waits for its output to be taken.
    fn queue(&mut self, data: &[u8], time_us: u64, flags: u32, picture: Sink<'_>) -> Result<()> {
        loop {
            self.check_time()?;
            match self.codec.dequeue_input_buffer(STEP).map_err(codec_error)? {
                DequeuedInputBufferResult::Buffer(mut buffer) => {
                    let room = buffer.buffer_mut();
                    if data.len() > room.len() {
                        return Err(failed(format!(
                            "a {}-byte unit does not fit the decoder's {} bytes",
                            data.len(),
                            room.len()
                        )));
                    }
                    for (to, from) in room.iter_mut().zip(data) {
                        to.write(*from);
                    }
                    self.codec
                        .queue_input_buffer(buffer, 0, data.len(), time_us, flags)
                        .map_err(codec_error)?;
                    self.moved = Instant::now();
                    return Ok(());
                }
                DequeuedInputBufferResult::TryAgainLater => self.drain(STEP, picture)?,
            }
        }
    }

    /// Take every picture the codec has ready, waiting `wait` for the
    /// first.
    fn drain(&mut self, wait: Duration, picture: Sink<'_>) -> Result<()> {
        let mut wait = wait;
        loop {
            match self
                .codec
                .dequeue_output_buffer(wait)
                .map_err(codec_error)?
            {
                DequeuedOutputBufferInfoResult::Buffer(buffer) => {
                    self.moved = Instant::now();
                    let info = *buffer.info();
                    let shown = info.size() > 0;
                    // Rendered, it goes to the reader's window; else dropped.
                    self.codec
                        .release_output_buffer(buffer, shown)
                        .map_err(codec_error)?;
                    if shown {
                        let time = info.presentation_time_us();
                        if self.shown_us.is_some_and(|last| time < last) {
                            tracing::warn!("The video decoder returned pictures out of order");
                        }
                        self.shown_us = Some(time);
                        self.take_picture(picture)?;
                    }
                    if info.flags() & FLAG_END_OF_STREAM != 0 {
                        self.ended = true;
                        return Ok(());
                    }
                    wait = Duration::ZERO;
                }
                DequeuedOutputBufferInfoResult::TryAgainLater => return Ok(()),
                DequeuedOutputBufferInfoResult::OutputFormatChanged
                | DequeuedOutputBufferInfoResult::OutputBuffersChanged => {}
            }
        }
    }

    /// The picture just rendered, from the reader, to `picture`. One that
    /// never arrives is skipped: a codec may drop a picture it renders.
    fn take_picture(&mut self, picture: Sink<'_>) -> Result<()> {
        let deadline = Instant::now() + PICTURE_WAIT;
        loop {
            match self.reader.acquire_next_image().map_err(codec_error)? {
                AcquireResult::Image(image) => {
                    self.missing = 0;
                    return hand(&image, picture);
                }
                AcquireResult::NoBufferAvailable if Instant::now() < deadline => {
                    std::thread::sleep(Duration::from_millis(1));
                }
                AcquireResult::NoBufferAvailable => {
                    self.missing += 1;
                    if self.missing >= MAX_MISSING {
                        return Err(failed("the decoder's pictures stopped reaching the reader"));
                    }
                    tracing::warn!("A rendered video picture never reached the reader");
                    return Ok(());
                }
                AcquireResult::MaxImagesAcquired => {
                    return Err(failed("the picture reader is full"));
                }
            }
        }
    }

    fn check_time(&self) -> Result<()> {
        if self.started.elapsed() > MAX_DECODE {
            return Err(failed(format!(
                "decoding took longer than {} s",
                MAX_DECODE.as_secs()
            )));
        }
        if self.moved.elapsed() > STALL {
            return Err(failed(format!(
                "the decoder stopped answering for {} s",
                STALL.as_secs()
            )));
        }
        Ok(())
    }
}

/// `image`'s visible part as a [`Picture`]: its crop, its planes and
/// strides as the reader gives them. The engine checks they hold it.
fn hand(image: &Image, picture: Sink<'_>) -> Result<()> {
    let crop = image.crop_rect().map_err(codec_error)?;
    let (left, top) = (to_usize(crop.left)?, to_usize(crop.top)?);
    let width = to_usize(crop.right - crop.left)?;
    let height = to_usize(crop.bottom - crop.top)?;
    let (y, y_stride, _) = plane(image, 0)?;
    let (u, u_stride, u_pixel) = plane(image, 1)?;
    let (v, v_stride, v_pixel) = plane(image, 2)?;
    if u_pixel != v_pixel {
        return Err(failed("the decoder's chroma planes differ in layout"));
    }
    // The crop's corner in each plane; chroma is half the size.
    let luma = top.checked_mul(y_stride).and_then(|n| n.checked_add(left));
    let chroma = |stride: usize| {
        (top / 2)
            .checked_mul(stride)?
            .checked_add((left / 2).checked_mul(u_pixel)?)
    };
    picture(&Picture {
        width,
        height,
        y: from(y, luma)?,
        y_stride,
        u: from(u, chroma(u_stride))?,
        u_stride,
        v: from(v, chroma(v_stride))?,
        v_stride,
        uv_pixel_stride: u_pixel,
    })
}

/// Plane `i` of `image`: its bytes, row stride and pixel stride.
fn plane(image: &Image, i: i32) -> Result<(&[u8], usize, usize)> {
    let data = image.plane_data(i).map_err(codec_error)?;
    let row = image.plane_row_stride(i).map_err(codec_error)?;
    let pixel = image.plane_pixel_stride(i).map_err(codec_error)?;
    Ok((data, to_usize(row)?, to_usize(pixel)?))
}

/// `data` from `at` on, if it reaches that far.
fn from(data: &[u8], at: Option<usize>) -> Result<&[u8]> {
    at.and_then(|at| data.get(at..))
        .ok_or_else(|| failed("the decoder's crop is outside its picture"))
}

fn to_usize(n: i32) -> Result<usize> {
    usize::try_from(n).map_err(|_| failed("the decoder gave a negative size"))
}

fn failed(why: impl Into<String>) -> AnimaError {
    AnimaError::VideoDecode(why.into())
}

fn codec_error(e: ndk::media_error::MediaError) -> AnimaError {
    failed(format!("the H.264 decoder failed: {e}"))
}
