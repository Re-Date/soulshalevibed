//! SkinsRestorer-like player skins: the `skins.json` store, `/skin` and `/skins` commands,
//! Mojang lookups and applying a skin to an online player or at join.

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, PoisonError};
use std::time::Duration;

use serde_json::{Map as JsonMap, Value};
use soulshale_game::level::Level;
use soulshale_game::player::{PacketSink, ProfileProperty};
use soulshale_protocol::packets::play::clientbound::SystemChat;
use soulshale_protocol::text::Component;
use soulshale_protocol::types::Uuid;
use soulshale_world::entity::EntityId;

use crate::frame::Frame;
use crate::global::Global;
use crate::world::WorldId;

/// The name of the skins file in the server directory (`--dir`).
const FILE_NAME: &str = "skins.json";
const MOJANG_LOOKUP: &str = "https://api.mojang.com/users/profiles/minecraft/";
const MOJANG_PROFILE: &str = "https://sessionserver.mojang.com/session/minecraft/profile/";
const HTTP_TIMEOUT: Duration = Duration::from_secs(10);

/// One player's custom skin in `skins.json`.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct SkinRecord {
    /// The player name the skin was stored for (display form).
    pub name: String,
    /// The `textures` property value from Mojang (base64-encoded JSON).
    pub value: Option<String>,
    /// Mojang's signature of `value`, when there is one.
    pub signature: Option<String>,
    /// A direct texture URL, when the skin was set by URL.
    pub url: Option<String>,
    /// Human-readable source (`Mojang (Notch)`, `URL: ...`).
    pub source: String,
    /// Unix timestamp (seconds) of the last change.
    pub updated_at: u64,
}

impl SkinRecord {
    /// The profile `textures` property this record gives `player_name` with `uuid`; `None`
    /// when the record has neither a value nor a URL.
    pub fn textures_property(&self, player_name: &str, uuid: u128) -> Option<ProfileProperty> {
        if let Some(value) = &self.value {
            return Some(ProfileProperty {
                name: "textures".to_owned(),
                value: value.clone(),
                signature: self.signature.clone(),
            });
        }
        let url = self.url.as_deref()?;
        Some(ProfileProperty {
            name: "textures".to_owned(),
            value: texture_value(url, uuid, player_name),
            signature: None,
        })
    }
}

/// The custom skins of the server, stored in `skins.json` below the server directory.
#[derive(Debug)]
pub struct SkinStore {
    path: PathBuf,
    state: Mutex<BTreeMap<String, SkinRecord>>,
}

impl SkinStore {
    /// Reads `skins.json` from `dir`. A missing file is an empty store; a damaged one is
    /// logged and treated as empty.
    pub fn load(dir: impl AsRef<Path>) -> Self {
        let path = dir.as_ref().join(FILE_NAME);
        let mut skins = BTreeMap::new();
        match std::fs::read_to_string(&path) {
            Ok(text) => match serde_json::from_str::<Value>(&text) {
                Ok(Value::Object(map)) => {
                    for (name, value) in map {
                        let Some(object) = value.as_object() else {
                            continue;
                        };
                        let field = |key: &str| {
                            object
                                .get(key)
                                .and_then(Value::as_str)
                                .filter(|s| !s.is_empty())
                                .map(str::to_owned)
                        };
                        let record = SkinRecord {
                            name: field("name").unwrap_or_else(|| name.clone()),
                            value: field("value"),
                            signature: field("signature"),
                            url: field("url"),
                            source: field("source").unwrap_or_default(),
                            updated_at: object
                                .get("updated_at")
                                .and_then(Value::as_u64)
                                .unwrap_or(0),
                        };
                        if record.value.is_none() && record.url.is_none() {
                            continue;
                        }
                        skins.insert(normalize_name(&name), record);
                    }
                }
                Ok(_) => log::warn!("{}: expected a JSON object", path.display()),
                Err(e) => log::warn!("Failed to parse {}: {e}", path.display()),
            },
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => {}
            Err(e) => log::warn!("Failed to read {}: {e}", path.display()),
        }
        Self {
            path,
            state: Mutex::new(skins),
        }
    }

    /// Stores `record` for `player`, replacing an earlier skin. The file is written at once.
    pub fn set(&self, player: &str, mut record: SkinRecord) -> bool {
        if player.is_empty() {
            return false;
        }
        record.name = player.to_owned();
        let key = normalize_name(player);
        let mut state = self.lock();
        state.insert(key, record);
        self.save(&state);
        true
    }

    /// Removes the custom skin of `player`. Returns whether there was one.
    pub fn clear(&self, player: &str) -> bool {
        let key = normalize_name(player);
        let mut state = self.lock();
        let existed = state.remove(&key).is_some();
        if existed {
            self.save(&state);
        }
        existed
    }

    /// A copy of the player's skin, if one is stored.
    pub fn get(&self, player: &str) -> Option<SkinRecord> {
        self.lock().get(&normalize_name(player)).cloned()
    }

    /// All stored skins, sorted by player name.
    pub fn list(&self) -> Vec<SkinRecord> {
        self.lock().values().cloned().collect()
    }

    /// The `textures` property of `player` for a join with `uuid`, if a skin is stored.
    pub fn textures_property(&self, player: &str, uuid: u128) -> Option<ProfileProperty> {
        self.lock()
            .get(&normalize_name(player))
            .and_then(|record| record.textures_property(player, uuid))
    }

    /// The path of the skins file.
    pub fn path(&self) -> &Path {
        &self.path
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, BTreeMap<String, SkinRecord>> {
        self.state.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn save(&self, state: &BTreeMap<String, SkinRecord>) {
        let mut map = JsonMap::new();
        for (key, record) in state {
            let mut object = JsonMap::new();
            object.insert("name".to_owned(), Value::String(record.name.clone()));
            if let Some(value) = &record.value {
                object.insert("value".to_owned(), Value::String(value.clone()));
            }
            if let Some(signature) = &record.signature {
                object.insert("signature".to_owned(), Value::String(signature.clone()));
            }
            if let Some(url) = &record.url {
                object.insert("url".to_owned(), Value::String(url.clone()));
            }
            object.insert("source".to_owned(), Value::String(record.source.clone()));
            object.insert("updated_at".to_owned(), Value::from(record.updated_at));
            map.insert(key.clone(), Value::Object(object));
        }
        let text = match serde_json::to_string_pretty(&Value::Object(map)) {
            Ok(text) => text,
            Err(e) => {
                log::error!("Failed to encode {}: {e}", self.path.display());
                return;
            }
        };
        if let Err(e) = soulshale_storage::files::write_atomic(&self.path, text.as_bytes(), false)
        {
            log::error!("Failed to write {}: {e}", self.path.display());
        }
    }
}

fn normalize_name(username: &str) -> String {
    username.to_lowercase()
}

fn now_secs() -> u64 {
    soulshale_platform::time::wall()
        .duration_since(soulshale_platform::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_secs())
}

/// A Minecraft profile name: 1 to 16 ASCII letters, digits or underscores.
fn is_valid_name(name: &str) -> bool {
    !name.is_empty()
        && name.len() <= 16
        && name
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '_')
}

/// A direct texture URL from the argument: `http://` or `https://`, or the bare
/// `textures.minecraft.net/texture/<hash>` form.
fn normalize_skin_url(arg: &str) -> Option<String> {
    let trimmed = arg.trim();
    let url = if trimmed.starts_with("http://") || trimmed.starts_with("https://") {
        trimmed.to_owned()
    } else if let Some(rest) = trimmed.strip_prefix("textures.minecraft.net/") {
        format!("http://textures.minecraft.net/{rest}")
    } else {
        return None;
    };
    if url.len() > 512
        || url
            .chars()
            .any(|c| c.is_whitespace() || c.is_control() || c == '"' || c == '\\')
    {
        return None;
    }
    Some(url)
}

fn record_from_url(url: String) -> SkinRecord {
    SkinRecord {
        name: String::new(),
        value: None,
        signature: None,
        url: Some(url.clone()),
        source: format!("URL: {url}"),
        updated_at: now_secs(),
    }
}

/// The base64 `textures` property value for a direct skin URL.
fn texture_value(url: &str, uuid: u128, name: &str) -> String {
    let millis = soulshale_platform::time::wall()
        .duration_since(soulshale_platform::time::UNIX_EPOCH)
        .map_or(0, |d| u64::try_from(d.as_millis()).unwrap_or(u64::MAX));
    let json = serde_json::json!({
        "timestamp": millis,
        "profileId": format!("{uuid:032x}"),
        "profileName": name,
        "textures": { "SKIN": { "url": url } },
    });
    base64_encode(json.to_string().as_bytes())
}

fn base64_encode(bytes: &[u8]) -> String {
    const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for chunk in bytes.chunks(3) {
        let b0 = u32::from(chunk[0]);
        let b1 = u32::from(chunk.get(1).copied().unwrap_or(0));
        let b2 = u32::from(chunk.get(2).copied().unwrap_or(0));
        let n = (b0 << 16) | (b1 << 8) | b2;
        let digit = |shift: u32| {
            let index = usize::try_from((n >> shift) & 63).unwrap_or(0);
            char::from(ALPHABET[index])
        };
        out.push(digit(18));
        out.push(digit(12));
        out.push(if chunk.len() > 1 { digit(6) } else { '=' });
        out.push(if chunk.len() > 2 { digit(0) } else { '=' });
    }
    out
}

fn send_system(sink: &dyn PacketSink, message: impl Into<String>) {
    sink.send(&SystemChat {
        content: Component::text(message.into()),
        overlay: false,
    });
}

fn is_admin(global: &Global, uuid: u128) -> bool {
    global.roster.access.op_level(uuid).is_some_and(|level| level >= 2)
}

/// A player to apply a skin to: the online name, UUID and world, or the offline UUID of a
/// valid name (with `world_hint` as its world).
fn resolve_target(
    global: &Global,
    target: &str,
    world_hint: WorldId,
) -> Option<(String, u128, WorldId)> {
    if let Some(entry) = global
        .roster
        .players
        .snapshot()
        .into_iter()
        .find(|p| p.name.eq_ignore_ascii_case(target))
    {
        return Some((entry.name, entry.uuid.0, entry.world));
    }
    is_valid_name(target).then(|| {
        (
            target.to_owned(),
            Uuid::offline(target).0,
            world_hint,
        )
    })
}

/// Applies `record` (or the default skin for `None`) to an online player now; when the player
/// is offline the skin stays stored for its next join. `world_hint` is used when the player is
/// no longer online.
pub(crate) fn apply_online(
    frame: &Arc<Frame>,
    world_hint: WorldId,
    uuid: u128,
    name: &str,
    record: Option<&SkinRecord>,
) {
    let property = record.and_then(|r| r.textures_property(name, uuid));
    let global = Arc::clone(&frame.global);
    let task_frame = Arc::clone(frame);
    let world = global
        .roster
        .players
        .snapshot()
        .into_iter()
        .find(|p| p.uuid.0 == uuid)
        .map_or(world_hint, |p| p.world);
    frame.run_in_world(
        world,
        Box::new(move |w: &mut crate::world::ServerWorld| {
            w.set_player_skin(&global, &task_frame, uuid, property);
        }),
    );
}

fn spawn_skin_task(task: impl FnOnce() + Send + 'static) -> bool {
    match soulshale_platform::thread::named("soulshale-skin".to_owned()).spawn(task) {
        Ok(_) => true,
        Err(e) => {
            log::warn!("Couldn't start a skin lookup thread: {e}");
            false
        }
    }
}

/// Looks the skin of a Minecraft player up in Mojang's APIs.
fn fetch_mojang_skin(name: &str) -> Result<SkinRecord, String> {
    let client = soulshale_platform::http::Client::new(&soulshale_platform::http::Config {
        timeout: Some(HTTP_TIMEOUT),
        any_status: true,
        user_agent: Some("Soulshale"),
        ..soulshale_platform::http::Config::default()
    });
    let response = client
        .get(format!("{MOJANG_LOOKUP}{name}"))
        .call()
        .map_err(|e| format!("Mojang API недоступен: {e}"))?;
    match response.status() {
        200 => {}
        204 | 404 => return Err(format!("игрок {name} не найден в Mojang")),
        status => return Err(format!("Mojang API вернул код {status}")),
    }
    let body = response
        .read_to_string(64 * 1024)
        .map_err(|e| format!("ошибка чтения ответа Mojang: {e}"))?;
    let lookup: Value = serde_json::from_str(&body)
        .map_err(|e| format!("некорректный ответ Mojang: {e}"))?;
    let id = lookup
        .get("id")
        .and_then(Value::as_str)
        .ok_or_else(|| "в ответе Mojang нет id игрока".to_owned())?;
    let real_name = lookup.get("name").and_then(Value::as_str).unwrap_or(name);

    let response = client
        .get(format!("{MOJANG_PROFILE}{id}"))
        .query("unsigned", "false")
        .call()
        .map_err(|e| format!("sessionserver Mojang недоступен: {e}"))?;
    if response.status() != 200 {
        return Err(format!(
            "sessionserver Mojang вернул код {}",
            response.status()
        ));
    }
    let body = response
        .read_to_string(256 * 1024)
        .map_err(|e| format!("ошибка чтения профиля Mojang: {e}"))?;
    let profile: Value = serde_json::from_str(&body)
        .map_err(|e| format!("некорректный профиль Mojang: {e}"))?;
    let properties = profile
        .get("properties")
        .and_then(Value::as_array)
        .ok_or_else(|| "в профиле Mojang нет свойств".to_owned())?;
    let textures = properties
        .iter()
        .find(|p| p.get("name").and_then(Value::as_str) == Some("textures"))
        .ok_or_else(|| format!("у игрока {real_name} нет скина"))?;
    let value = textures
        .get("value")
        .and_then(Value::as_str)
        .filter(|v| !v.is_empty())
        .ok_or_else(|| "в профиле Mojang нет значения скина".to_owned())?;
    let signature = textures
        .get("signature")
        .and_then(Value::as_str)
        .filter(|s| !s.is_empty())
        .map(str::to_owned);
    Ok(SkinRecord {
        name: real_name.to_owned(),
        value: Some(value.to_owned()),
        signature,
        url: None,
        source: format!("Mojang ({real_name})"),
        updated_at: now_secs(),
    })
}

/// Handles `/skin` and `/skins` of a player before the normal command dispatcher. Returns
/// `None` when the command is not a skin command; `Some(kick)` when it was handled.
#[allow(clippy::too_many_lines, reason = "the skin command set of a player in one place")]
pub(crate) fn handle_player_command(
    level: &mut Level,
    global: &Global,
    frame: &Arc<Frame>,
    id: EntityId,
    world: WorldId,
    uuid: u128,
    command: &str,
) -> Option<Option<Component>> {
    let text = command.trim_start_matches('/').trim();
    let mut parts = text.split_whitespace();
    let name = parts.next()?;
    let admin_alias = name.eq_ignore_ascii_case("skins");
    if !admin_alias && !name.eq_ignore_ascii_case("skin") {
        return None;
    }
    let args: Vec<&str> = parts.collect();
    let (player_name, locked, sink) = {
        let player = level.entities.player(id)?;
        (
            player.profile.name.clone(),
            player.connection.auth.locked,
            Arc::clone(&player.connection.sink),
        )
    };
    let reply = |message: &str| send_system(sink.as_ref(), message);
    if locked {
        reply("Сначала войдите в игру: /login <пароль>");
        return Some(None);
    }
    let admin = is_admin(global, uuid);
    let usage = "Использование: /skin set <ник|url>, /skin clear, /skin info";
    let admin_usage =
        "Использование: /skin set <ник> <ник|url>, /skin clear <ник>, /skin list";

    if admin_alias {
        if !admin {
            reply("У вас нет прав на эту команду");
            return Some(None);
        }
        match args.as_slice() {
            ["list"] => {
                let skins = frame.skins.list();
                if skins.is_empty() {
                    reply("Установленных скинов нет");
                } else {
                    let list: Vec<String> = skins
                        .iter()
                        .map(|record| format!("{} ({})", record.name, record.source))
                        .collect();
                    reply(&format!("Скины: {}", list.join(", ")));
                }
            }
            ["clear", target] => {
                let Some((target_name, target_uuid, target_world)) =
                    resolve_target(global, target, world)
                else {
                    reply("Некорректный ник игрока");
                    return Some(None);
                };
                frame.skins.clear(&target_name);
                apply_online(frame, target_world, target_uuid, &target_name, None);
                reply(&format!(
                    "Скин игрока {target_name} сброшен на стандартный"
                ));
            }
            ["set", target, arg] => {
                let Some((target_name, target_uuid, target_world)) =
                    resolve_target(global, target, world)
                else {
                    reply("Некорректный ник игрока");
                    return Some(None);
                };
                set_skin_for(
                    frame,
                    &sink,
                    &reply,
                    target_name,
                    target_uuid,
                    target_world,
                    arg,
                );
            }
            _ => reply(admin_usage),
        }
        return Some(None);
    }

    match args.as_slice() {
        [] | ["help"] => {
            if frame.skins.get(&player_name).is_some() {
                reply("Ваш скин установлен. /skin set <ник|url>, /skin clear, /skin info");
            } else {
                reply(usage);
            }
        }
        ["set", arg] => {
            set_skin_for(frame, &sink, &reply, player_name, uuid, world, arg);
        }
        ["set", target, arg] => {
            if !admin {
                reply("У вас нет прав на эту команду");
                return Some(None);
            }
            let Some((target_name, target_uuid, target_world)) =
                resolve_target(global, target, world)
            else {
                reply("Некорректный ник игрока");
                return Some(None);
            };
            set_skin_for(
                frame,
                &sink,
                &reply,
                target_name,
                target_uuid,
                target_world,
                arg,
            );
        }
        ["clear"] => {
            frame.skins.clear(&player_name);
            apply_online(frame, world, uuid, &player_name, None);
            reply("Скин сброшен на стандартный");
        }
        ["clear", target] => {
            if !admin {
                reply("У вас нет прав на эту команду");
                return Some(None);
            }
            let Some((target_name, target_uuid, target_world)) =
                resolve_target(global, target, world)
            else {
                reply("Некорректный ник игрока");
                return Some(None);
            };
            frame.skins.clear(&target_name);
            apply_online(frame, target_world, target_uuid, &target_name, None);
            reply(&format!(
                "Скин игрока {target_name} сброшен на стандартный"
            ));
        }
        ["info"] => match frame.skins.get(&player_name) {
            Some(record) => reply(&format!("Ваш скин: {}", record.source)),
            None => reply("У вас стандартный скин"),
        },
        ["info", target] => {
            if !admin {
                reply("У вас нет прав на эту команду");
                return Some(None);
            }
            match frame.skins.get(target) {
                Some(record) => reply(&format!("Скин игрока {}: {}", record.name, record.source)),
                None => reply(&format!("У игрока {target} стандартный скин")),
            }
        }
        ["list"] => {
            if !admin {
                reply("У вас нет прав на эту команду");
                return Some(None);
            }
            let skins = frame.skins.list();
            if skins.is_empty() {
                reply("Установленных скинов нет");
            } else {
                let list: Vec<String> = skins
                    .iter()
                    .map(|record| format!("{} ({})", record.name, record.source))
                    .collect();
                reply(&format!("Скины: {}", list.join(", ")));
            }
        }
        _ => reply(usage),
    }
    Some(None)
}

/// Sets the skin of the target player from a URL (at once) or from a Mojang name (on a
/// background thread, replying to `sink`).
#[allow(clippy::too_many_arguments, reason = "the target, the caller's sink and its reply")]
fn set_skin_for(
    frame: &Arc<Frame>,
    sink: &Arc<dyn PacketSink>,
    reply: &impl Fn(&str),
    target_name: String,
    target_uuid: u128,
    target_world: WorldId,
    arg: &str,
) {
    if let Some(url) = normalize_skin_url(arg) {
        let record = record_from_url(url);
        frame.skins.set(&target_name, record.clone());
        apply_online(frame, target_world, target_uuid, &target_name, Some(&record));
        reply(&format!("Скин игрока {target_name} установлен"));
        return;
    }
    if !is_valid_name(arg) {
        reply("Укажите ник игрока Minecraft или ссылку http(s):// на скин");
        return;
    }
    reply(&format!("Загружаю скин игрока {arg}..."));
    let store = Arc::clone(&frame.skins);
    let frame2 = Arc::clone(frame);
    let sink2 = Arc::clone(sink);
    let lookup = arg.to_owned();
    let started = spawn_skin_task(move || match fetch_mojang_skin(&lookup) {
        Ok(record) => {
            store.set(&target_name, record.clone());
            apply_online(
                &frame2,
                target_world,
                target_uuid,
                &target_name,
                Some(&record),
            );
            send_system(
                sink2.as_ref(),
                format!("Скин игрока {target_name} установлен"),
            );
        }
        Err(e) => send_system(
            sink2.as_ref(),
            format!("Не удалось установить скин: {e}"),
        ),
    });
    if !started {
        reply("Не удалось запустить загрузку скина");
    }
}

/// `skin list`, `skin info <ник>`, `skin set <ник> <ник|url>` and `skin clear <ник>` of the
/// console, RCON and the control socket. Returns the reply when `line` is such a command.
pub(crate) fn run_console_command(
    frame: &Arc<Frame>,
    global: &Global,
    line: &str,
) -> Option<String> {
    let command = crate::commands::command_text(line);
    let mut parts = command.split_whitespace();
    let name = parts.next()?;
    if !name.eq_ignore_ascii_case("skin") && !name.eq_ignore_ascii_case("skins") {
        return None;
    }
    let args: Vec<&str> = parts.collect();
    let usage = "Использование: skin set <ник> <ник|url>, skin clear <ник>, skin info <ник>, skin list";
    match args.as_slice() {
        ["list"] => {
            let skins = frame.skins.list();
            if skins.is_empty() {
                Some("Установленных скинов нет".to_owned())
            } else {
                let list: Vec<String> = skins
                    .iter()
                    .map(|record| format!("{} ({})", record.name, record.source))
                    .collect();
                Some(format!("Скины: {}", list.join(", ")))
            }
        }
        ["info", target] => Some(match frame.skins.get(target) {
            Some(record) => format!("Скин игрока {}: {}", record.name, record.source),
            None => format!("У игрока {target} стандартный скин"),
        }),
        ["clear", target] => {
            let Some((target_name, target_uuid, target_world)) =
                resolve_target(global, target, WorldId(0))
            else {
                return Some("Некорректный ник игрока".to_owned());
            };
            frame.skins.clear(&target_name);
            apply_online(frame, target_world, target_uuid, &target_name, None);
            Some(format!(
                "Скин игрока {target_name} сброшен на стандартный"
            ))
        }
        ["set", target, arg] => {
            let Some((target_name, target_uuid, target_world)) =
                resolve_target(global, target, WorldId(0))
            else {
                return Some("Некорректный ник игрока".to_owned());
            };
            if let Some(url) = normalize_skin_url(arg) {
                let record = record_from_url(url);
                frame.skins.set(&target_name, record.clone());
                apply_online(frame, target_world, target_uuid, &target_name, Some(&record));
                return Some(format!("Скин игрока {target_name} установлен"));
            }
            if !is_valid_name(arg) {
                return Some(
                    "Укажите ник игрока Minecraft или ссылку http(s):// на скин".to_owned(),
                );
            }
            let store = Arc::clone(&frame.skins);
            let frame2 = Arc::clone(frame);
            let lookup = (*arg).to_owned();
            let worker_target = target_name.clone();
            let pending = format!("Загружаю скин игрока {arg} для {target_name}...");
            let started = spawn_skin_task(move || match fetch_mojang_skin(&lookup) {
                Ok(record) => {
                    store.set(&worker_target, record.clone());
                    apply_online(
                        &frame2,
                        target_world,
                        target_uuid,
                        &worker_target,
                        Some(&record),
                    );
                    log::info!("Скин игрока {worker_target} установлен");
                }
                Err(e) => log::warn!("Не удалось установить скин игрока {worker_target}: {e}"),
            });
            if started {
                Some(pending)
            } else {
                Some("Не удалось запустить загрузку скина".to_owned())
            }
        }
        _ => Some(usage.to_owned()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn url_property_and_store_lifecycle() {
        let value = texture_value("http://textures.minecraft.net/texture/abc", 0x1234, "Steve");
        // The value is base64 JSON with the URL in the SKIN texture.
        let decoded = String::from_utf8(base64_decode(&value).unwrap_or_default())
            .unwrap_or_default();
        assert!(decoded.contains("\"url\":\"http://textures.minecraft.net/texture/abc\""));
        assert!(decoded.contains("\"profileName\":\"Steve\""));
        assert!(decoded.contains("\"profileId\":\"00000000000000000000000000001234\""));

        assert_eq!(
            normalize_skin_url("textures.minecraft.net/texture/abc").as_deref(),
            Some("http://textures.minecraft.net/texture/abc")
        );
        assert_eq!(
            normalize_skin_url("https://example.com/skin.png").as_deref(),
            Some("https://example.com/skin.png")
        );
        assert!(normalize_skin_url("Notch").is_none());

        let dir = std::env::temp_dir().join(format!("soulshale-skins-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let store = SkinStore::load(&dir);
        let record = record_from_url("http://textures.minecraft.net/texture/abc".to_owned());
        assert!(store.set("Steve", record));
        assert!(store.get("steve").is_some());
        assert!(store.get("STEVE").is_some());
        let property = store.textures_property("Steve", 0x1234).expect("property");
        assert_eq!(property.name, "textures");
        assert!(property.signature.is_none());

        let reloaded = SkinStore::load(&dir);
        let record = reloaded.get("steve").expect("reloaded");
        assert_eq!(record.name, "Steve");
        assert_eq!(
            record.url.as_deref(),
            Some("http://textures.minecraft.net/texture/abc")
        );
        assert_eq!(reloaded.list().len(), 1);
        assert!(reloaded.clear("Steve"));
        assert!(!reloaded.clear("Steve"));
        assert!(reloaded.get("Steve").is_none());
        let _ = std::fs::remove_dir_all(&dir);
    }

    fn base64_decode(text: &str) -> Option<Vec<u8>> {
        let mut out = Vec::new();
        let mut buffer = 0u32;
        let mut bits = 0u32;
        for byte in text.bytes() {
            if byte == b'=' {
                break;
            }
            let value = match byte {
                b'A'..=b'Z' => byte - b'A',
                b'a'..=b'z' => byte - b'a' + 26,
                b'0'..=b'9' => byte - b'0' + 52,
                b'+' => 62,
                b'/' => 63,
                _ => return None,
            };
            buffer = (buffer << 6) | u32::from(value);
            bits += 6;
            if bits >= 8 {
                bits -= 8;
                out.push(u8::try_from((buffer >> bits) & 0xff).ok()?);
            }
        }
        Some(out)
    }
}
