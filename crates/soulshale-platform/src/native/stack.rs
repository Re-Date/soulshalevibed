//! Stack sampling: on Linux a real-time signal and the symbol tables of the loaded modules;
//! elsewhere none.

#[cfg(any(target_os = "linux", target_os = "android"))]
mod elf;
#[cfg(any(target_os = "linux", target_os = "android"))]
mod linux;

use std::time::Duration;

use super::Native;
use crate::stack::{StackThread, Stacks};

#[cfg(any(target_os = "linux", target_os = "android"))]
impl Stacks for Native {
    const SAMPLES: bool = true;

    fn current() -> StackThread {
        linux::current()
    }

    fn sample(thread: StackThread, timeout: Duration) -> Option<Vec<usize>> {
        linux::sample(thread, timeout)
    }

    fn threads() -> Vec<(StackThread, String)> {
        linux::threads()
    }

    fn describe(addresses: &[usize]) -> Vec<String> {
        elf::describe(addresses)
    }
}

#[cfg(not(any(target_os = "linux", target_os = "android")))]
impl Stacks for Native {
    const SAMPLES: bool = false;

    fn current() -> StackThread {
        StackThread(0)
    }

    fn sample(_thread: StackThread, _timeout: Duration) -> Option<Vec<usize>> {
        None
    }

    fn threads() -> Vec<(StackThread, String)> {
        Vec::new()
    }

    fn describe(addresses: &[usize]) -> Vec<String> {
        addresses.iter().map(|a| format!("{a:#x}")).collect()
    }
}
