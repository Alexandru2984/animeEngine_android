//! Engine instances, by handle.
//!
//! The app holds a number, never a pointer: a handle that was never given
//! out, or whose engine is gone, is an error the app is told about — not
//! memory read after it was freed. Each instance lives on the thread that
//! made it, its runtime's render thread, and is only reachable there: the
//! scene (scripts included) is not shared between threads, and no lock is
//! held across a frame. A handle used on another thread is refused, by
//! name.

use std::cell::RefCell;
use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::Mutex;
use std::thread::ThreadId;

use crate::engine::Engine;

/// Handles start at 1, so 0 can mean "none" on the app's side.
static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);

/// Every live handle and the thread its engine lives on: for telling a
/// wrong thread from a stale handle, and for counting.
static OWNERS: Mutex<Option<HashMap<i64, ThreadId>>> = Mutex::new(None);

fn owners<R>(f: impl FnOnce(&mut HashMap<i64, ThreadId>) -> R) -> R {
    // A panic elsewhere while holding this cannot leave the map half
    // written (each use is one insert, remove or read), so a poisoned lock
    // is still good.
    let mut guard = OWNERS.lock().unwrap_or_else(|p| p.into_inner());
    f(guard.get_or_insert_with(HashMap::new))
}

/// An engine and its handle; leaving the registry by any road — destroyed,
/// or its thread ending — takes the handle off the owners' list.
struct Slot {
    handle: i64,
    engine: Engine,
}

impl Drop for Slot {
    fn drop(&mut self) {
        owners(|o| o.remove(&self.handle));
    }
}

thread_local! {
    static ENGINES: RefCell<HashMap<i64, Slot>> = RefCell::new(HashMap::new());
}

/// Keep `engine` on this thread; its handle.
pub fn insert(engine: Engine) -> i64 {
    let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
    owners(|o| o.insert(handle, std::thread::current().id()));
    ENGINES.with(|e| e.borrow_mut().insert(handle, Slot { handle, engine }));
    handle
}

fn missing(handle: i64) -> String {
    match owners(|o| o.get(&handle).copied()) {
        Some(thread) => format!(
            "engine {handle} belongs to another thread ({thread:?}); \
             it may only be used on the thread that created it"
        ),
        None => format!("engine {handle} does not exist (never created, or destroyed)"),
    }
}

/// Run `f` on the engine `handle` names.
pub fn with<R>(handle: i64, f: impl FnOnce(&mut Engine) -> R) -> Result<R, String> {
    ENGINES.with(|engines| {
        // Taken out for the call, so `f` may reach the registry (a nested
        // call of its own) without a double borrow.
        let slot = engines.borrow_mut().remove(&handle);
        let Some(mut slot) = slot else {
            return Err(missing(handle));
        };
        let result = f(&mut slot.engine);
        engines.borrow_mut().insert(handle, slot);
        Ok(result)
    })
}

/// Drop the engine `handle` names: its surface first, then the scene.
/// `false` when there was none on this thread to drop.
pub fn remove(handle: i64) -> bool {
    let slot = ENGINES.with(|e| e.borrow_mut().remove(&handle));
    slot.is_some()
}

/// How many engines are alive, on every thread.
pub fn live() -> usize {
    owners(|o| o.len())
}

/// Whether `handle` names an engine alive on some thread.
#[cfg(test)]
pub fn is_live(handle: i64) -> bool {
    owners(|o| o.contains_key(&handle))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn engine() -> Engine {
        crate::test_dirs();
        Engine::load()
    }

    #[test]
    fn a_handle_works_until_removed_and_never_after() {
        let h = insert(engine());
        assert!(h > 0);
        assert!(is_live(h));
        assert!(live() >= 1);
        assert!(with(h, |e| e.is_running()).unwrap());
        assert!(remove(h));
        assert!(!remove(h), "a second destroy finds nothing to drop");
        let err = with(h, |_| ()).unwrap_err();
        assert!(err.contains("does not exist"), "{err}");
        assert!(!is_live(h));
    }

    #[test]
    fn handles_are_never_reused() {
        let a = insert(engine());
        assert!(remove(a));
        let b = insert(engine());
        assert_ne!(a, b);
        assert!(remove(b));
    }

    #[test]
    fn another_thread_cannot_reach_an_engine() {
        let h = insert(engine());
        let err = std::thread::spawn(move || with(h, |_| ()).unwrap_err())
            .join()
            .unwrap();
        assert!(err.contains("another thread"), "{err}");
        // Nor destroy it.
        assert!(!std::thread::spawn(move || remove(h)).join().unwrap());
        assert!(remove(h));
    }

    #[test]
    fn a_thread_ending_drops_its_engines() {
        let h = std::thread::spawn(|| insert(engine())).join().unwrap();
        assert!(!is_live(h), "handle {h} outlived its thread");
    }
}
