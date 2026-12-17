//! The server's language table (`en_us`): texts the simulation compares as strings
//! (`Component.getString`).

use std::sync::{Arc, OnceLock};

use soulshale_protocol::text::Language;

/// The installed language table; data is frozen for the process.
static LANGUAGE: OnceLock<Arc<Language>> = OnceLock::new();

/// Installs the server's language table (later calls are ignored).
pub fn install_language(language: Arc<Language>) {
    let _ = LANGUAGE.set(language);
}

/// The text of the translation key `key` in the server's language (`None`: the key shows).
pub fn translate(key: &str) -> Option<String> {
    LANGUAGE.get()?.get(key).map(str::to_owned)
}
