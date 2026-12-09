//! What only exists on Android: the native window wgpu draws into, and
//! logcat.

use std::ffi::CString;
use std::io::Write;
use std::os::raw::{c_char, c_int};

use tracing_subscriber::fmt::format::Writer;
use tracing_subscriber::fmt::{FmtContext, FormatEvent, FormatFields};
use tracing_subscriber::registry::LookupSpan;

use raw_window_handle::{
    DisplayHandle, HandleError, HasDisplayHandle, HasWindowHandle, WindowHandle,
};

/// An `ANativeWindow` as wgpu takes one. `NativeWindow` holds one reference
/// to it (released on drop) and gives the window handle; the display on
/// Android is always the one there is.
pub struct Window(pub ndk::native_window::NativeWindow);

impl HasWindowHandle for Window {
    fn window_handle(&self) -> Result<WindowHandle<'_>, HandleError> {
        self.0.window_handle()
    }
}

impl HasDisplayHandle for Window {
    fn display_handle(&self) -> Result<DisplayHandle<'_>, HandleError> {
        Ok(DisplayHandle::android())
    }
}

const TAG: &[u8] = b"animaEngine\0";

#[link(name = "log")]
extern "C" {
    fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
}

// android/log.h
const ANDROID_LOG_DEBUG: c_int = 3;
const ANDROID_LOG_INFO: c_int = 4;
const ANDROID_LOG_WARN: c_int = 5;
const ANDROID_LOG_ERROR: c_int = 6;

fn write_log(priority: c_int, text: &[u8]) {
    // A NUL inside the text would end it early; there is none in what
    // tracing formats, but cut there rather than drop the line.
    let text = text.split(|&b| b == 0).next().unwrap_or_default();
    let Ok(text) = CString::new(text.trim_ascii_end()) else {
        return;
    };
    // SAFETY: both pointers are NUL-terminated strings that outlive the call.
    unsafe {
        __android_log_write(priority, TAG.as_ptr().cast(), text.as_ptr());
    }
}

/// One tracing event, written to logcat as one line when dropped.
pub struct Line {
    priority: c_int,
    buf: Vec<u8>,
}

impl Write for Line {
    fn write(&mut self, data: &[u8]) -> std::io::Result<usize> {
        self.buf.extend_from_slice(data);
        Ok(data.len())
    }

    fn flush(&mut self) -> std::io::Result<()> {
        Ok(())
    }
}

impl Drop for Line {
    fn drop(&mut self) {
        if !self.buf.is_empty() {
            write_log(self.priority, &self.buf);
        }
    }
}

pub struct Logcat;

impl<'a> tracing_subscriber::fmt::MakeWriter<'a> for Logcat {
    type Writer = Line;

    fn make_writer(&'a self) -> Line {
        Line {
            priority: ANDROID_LOG_INFO,
            buf: Vec::new(),
        }
    }

    fn make_writer_for(&'a self, meta: &tracing::Metadata<'_>) -> Line {
        let priority = match *meta.level() {
            tracing::Level::ERROR => ANDROID_LOG_ERROR,
            tracing::Level::WARN => ANDROID_LOG_WARN,
            tracing::Level::INFO => ANDROID_LOG_INFO,
            _ => ANDROID_LOG_DEBUG,
        };
        Line {
            priority,
            buf: Vec::new(),
        }
    }
}

/// An event as its level and its own words: none of the spans around it.
struct Plain;

impl<S, N> FormatEvent<S, N> for Plain
where
    S: tracing::Subscriber + for<'a> LookupSpan<'a>,
    N: for<'a> FormatFields<'a> + 'static,
{
    fn format_event(
        &self,
        ctx: &FmtContext<'_, S, N>,
        mut writer: Writer<'_>,
        event: &tracing::Event<'_>,
    ) -> std::fmt::Result {
        write!(writer, "{} ", event.metadata().level())?;
        ctx.format_fields(writer.by_ref(), event)?;
        writeln!(writer)
    }
}

/// Send the engine's tracing to logcat, and a panic's message with it —
/// stderr goes nowhere in an app. Once per process. `verbose` for a debug
/// build of the app: the library itself is always built optimized.
pub fn init_logging(verbose: bool) {
    let logs = tracing_subscriber::fmt()
        .with_writer(Logcat)
        .with_ansi(false)
        .without_time()
        .with_target(false);
    // A release build says only what went wrong, and without the engine's
    // spans: theirs carry whole paths (`load_asset{asset_path=…}`), where
    // a warning itself names a file by its name alone.
    let installed = if verbose {
        logs.with_max_level(tracing::Level::INFO).try_init()
    } else {
        logs.with_max_level(tracing::Level::WARN)
            .event_format(Plain)
            .try_init()
    }
    .is_ok();
    if installed {
        let previous = std::panic::take_hook();
        std::panic::set_hook(Box::new(move |info| {
            let mut line = Line {
                priority: ANDROID_LOG_ERROR,
                buf: Vec::new(),
            };
            let _ = write!(line, "panic: {info}");
            drop(line);
            previous(info);
        }));
    }
}
