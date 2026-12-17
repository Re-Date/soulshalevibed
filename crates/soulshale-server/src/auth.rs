//! AuthMe-like accounts of offline-mode players: the `authme.json` store, password hashes and
//! which accounts are authenticated online right now.

use std::collections::{BTreeMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, PoisonError};

use serde_json::{Map as JsonMap, Value};
use sha2::{Digest, Sha256};
use soulshale_base::Vec3;
use soulshale_game::level::Level;
use soulshale_game::player::{Body, PacketSink};
use soulshale_protocol::packets::play::clientbound::SystemChat;
use soulshale_protocol::text::Component;
use soulshale_world::entity::{EntityFlags, EntityId, Rotation};

use crate::frame::Frame;
use crate::global::Global;
use crate::world::WorldId;

/// The name of the accounts file in the server directory (`--dir`).
const FILE_NAME: &str = "authme.json";

/// One account in `authme.json`.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct AuthRecord {
    /// `$SHA$<salt_hex>$<sha256_hex>`, where the hash is over `<salt_hex><password>`.
    pub password_hash: String,
    /// The IP of the last login, without the port.
    pub last_ip: String,
    /// Unix timestamp (seconds) of the last login.
    pub last_login: u64,
    /// `x, y, z, yaw, pitch, dimension` of the last quit in an authenticated state.
    pub quit_location: Option<String>,
}

#[derive(Debug, Default)]
struct State {
    accounts: BTreeMap<String, AuthRecord>,
    /// Lower-case names of authenticated players currently online (anti-kick).
    authorized_online: HashSet<String>,
}

/// The accounts of the server, stored in `authme.json` below the server directory.
#[derive(Debug)]
pub struct AuthStore {
    path: PathBuf,
    state: Mutex<State>,
}

impl AuthStore {
    /// Reads `authme.json` from `dir`. A missing file is an empty store; a damaged one is
    /// logged and treated as empty.
    pub fn load(dir: impl AsRef<Path>) -> Self {
        let path = dir.as_ref().join(FILE_NAME);
        let mut accounts = BTreeMap::new();
        match std::fs::read_to_string(&path) {
            Ok(text) => match serde_json::from_str::<Value>(&text) {
                Ok(Value::Object(map)) => {
                    for (name, value) in map {
                        let Some(object) = value.as_object() else {
                            continue;
                        };
                        let field = |key: &str| {
                            object.get(key).and_then(Value::as_str).map(str::to_owned)
                        };
                        let password_hash = field("password_hash").unwrap_or_default();
                        if password_hash.is_empty() {
                            continue;
                        }
                        accounts.insert(
                            normalize_name(&name),
                            AuthRecord {
                                password_hash,
                                last_ip: field("last_ip").unwrap_or_default(),
                                last_login: object
                                    .get("last_login")
                                    .and_then(Value::as_u64)
                                    .unwrap_or(0),
                                quit_location: field("quit_location"),
                            },
                        );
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
            state: Mutex::new(State {
                accounts,
                authorized_online: HashSet::new(),
            }),
        }
    }

    /// Creates an account. Returns `false` when it already exists or the name or password is
    /// empty. The file is written at once.
    pub fn register(&self, username: &str, password: &str, ip: &str) -> bool {
        if username.is_empty() || password.is_empty() {
            return false;
        }
        let key = normalize_name(username);
        let mut state = self.lock();
        if state.accounts.contains_key(&key) {
            return false;
        }
        state.accounts.insert(
            key,
            AuthRecord {
                password_hash: hash_password(password),
                last_ip: ip.to_owned(),
                last_login: 0,
                quit_location: None,
            },
        );
        self.save(&state);
        true
    }

    /// Whether the account exists and `password` matches its hash.
    pub fn check_password(&self, username: &str, password: &str) -> bool {
        let state = self.lock();
        state
            .accounts
            .get(&normalize_name(username))
            .is_some_and(|record| verify_password(&record.password_hash, password))
    }

    /// Replaces the password after checking the old one. Returns `false` when the account is
    /// missing, the old password is wrong or the new one is empty.
    pub fn change_password(&self, username: &str, old_password: &str, new_password: &str) -> bool {
        if new_password.is_empty() {
            return false;
        }
        let key = normalize_name(username);
        let mut state = self.lock();
        let Some(record) = state.accounts.get_mut(&key) else {
            return false;
        };
        if !verify_password(&record.password_hash, old_password) {
            return false;
        }
        record.password_hash = hash_password(new_password);
        self.save(&state);
        true
    }

    /// Removes the account and its online authorization. Returns whether it existed.
    pub fn unregister(&self, username: &str) -> bool {
        let key = normalize_name(username);
        let mut state = self.lock();
        let existed = state.accounts.remove(&key).is_some();
        state.authorized_online.remove(&key);
        if existed {
            self.save(&state);
        }
        existed
    }

    /// Records a successful login: its IP (without port) and Unix time in seconds.
    pub fn record_login(&self, username: &str, ip: &str, time: u64) -> bool {
        let key = normalize_name(username);
        let mut state = self.lock();
        let Some(record) = state.accounts.get_mut(&key) else {
            return false;
        };
        record.last_ip = ip.to_owned();
        record.last_login = time;
        self.save(&state);
        true
    }

    /// Records the location of the last quit in an authenticated state.
    pub fn record_quit(&self, username: &str, location: impl Into<Option<String>>) -> bool {
        let key = normalize_name(username);
        let mut state = self.lock();
        let Some(record) = state.accounts.get_mut(&key) else {
            return false;
        };
        record.quit_location = location.into();
        self.save(&state);
        true
    }

    /// Marks an account as authenticated online (anti-kick and quit saving).
    pub fn set_online(&self, username: &str) {
        self.lock()
            .authorized_online
            .insert(normalize_name(username));
    }

    /// Clears the online authorization of a player that left.
    pub fn clear_online(&self, username: &str) {
        self.lock()
            .authorized_online
            .remove(&normalize_name(username));
    }

    /// Whether an authenticated player with this name is online right now.
    pub fn is_authorized_online(&self, username: &str) -> bool {
        self.lock()
            .authorized_online
            .contains(&normalize_name(username))
    }

    /// A copy of the account, if it exists.
    pub fn get(&self, username: &str) -> Option<AuthRecord> {
        self.lock().accounts.get(&normalize_name(username)).cloned()
    }

    /// Whether an account with this name exists.
    pub fn has_account(&self, username: &str) -> bool {
        self.lock().accounts.contains_key(&normalize_name(username))
    }

    /// The path of the accounts file.
    pub fn path(&self) -> &Path {
        &self.path
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn save(&self, state: &State) {
        let mut map = JsonMap::new();
        for (name, record) in &state.accounts {
            let mut object = JsonMap::new();
            object.insert("password_hash".to_owned(), Value::String(record.password_hash.clone()));
            object.insert("last_ip".to_owned(), Value::String(record.last_ip.clone()));
            object.insert("last_login".to_owned(), Value::from(record.last_login));
            object.insert(
                "quit_location".to_owned(),
                match &record.quit_location {
                    Some(location) => Value::String(location.clone()),
                    None => Value::Null,
                },
            );
            map.insert(name.clone(), Value::Object(object));
        }
        let text = match serde_json::to_string_pretty(&Value::Object(map)) {
            Ok(text) => text,
            Err(e) => {
                log::error!("Failed to encode {}: {e}", self.path.display());
                return;
            }
        };
        if let Err(e) = soulshale_storage::files::write_atomic(&self.path, text.as_bytes(), false) {
            log::error!("Failed to write {}: {e}", self.path.display());
        }
    }
}

fn normalize_name(username: &str) -> String {
    username.to_lowercase()
}

fn sha256_hex(bytes: &[u8]) -> String {
    let digest = Sha256::digest(bytes);
    let mut out = String::with_capacity(digest.len() * 2);
    for byte in digest {
        use std::fmt::Write as _;
        let _ = write!(out, "{byte:02x}");
    }
    out
}

fn hash_password(password: &str) -> String {
    let salt: [u8; 16] = soulshale_net::rand_bytes();
    let mut salt_hex = String::with_capacity(32);
    for byte in salt {
        use std::fmt::Write as _;
        let _ = write!(salt_hex, "{byte:02x}");
    }
    let hash = sha256_hex(format!("{salt_hex}{password}").as_bytes());
    format!("$SHA${salt_hex}${hash}")
}

fn verify_password(stored: &str, password: &str) -> bool {
    let mut parts = stored.split('$');
    let (Some(""), Some("SHA"), Some(salt), Some(expected), None) =
        (parts.next(), parts.next(), parts.next(), parts.next(), parts.next())
    else {
        return false;
    };
    let actual = sha256_hex(format!("{salt}{password}").as_bytes());
    constant_time_eq(expected.as_bytes(), actual.as_bytes())
}

fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut difference = 0u8;
    for (x, y) in a.iter().zip(b) {
        difference |= x ^ y;
    }
    difference == 0
}

fn now_secs() -> u64 {
    soulshale_platform::time::wall()
        .duration_since(soulshale_platform::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_secs())
}

fn send_system(sink: &dyn PacketSink, message: impl Into<String>) {
    sink.send(&SystemChat {
        content: Component::text(message),
        overlay: false,
    });
}

struct QuitLocation {
    pos: Vec3,
    yaw: f32,
    pitch: f32,
    dimension: String,
}

fn parse_quit_location(raw: &str) -> Option<QuitLocation> {
    let mut parts = raw.split(',').map(str::trim);
    let x = parts.next()?.parse::<f64>().ok()?;
    let y = parts.next()?.parse::<f64>().ok()?;
    let z = parts.next()?.parse::<f64>().ok()?;
    let yaw = parts.next()?.parse::<f32>().ok()?;
    let pitch = parts.next()?.parse::<f32>().ok()?;
    let dimension = parts.next()?.to_owned();
    if parts.next().is_some() {
        return None;
    }
    Some(QuitLocation {
        pos: Vec3::new(x, y, z),
        yaw,
        pitch,
        dimension,
    })
}

fn teleport_in_level(level: &mut Level, id: EntityId, pos: Vec3, y_rot: f32, x_rot: f32) {
    let entities = &mut level.entities;
    let Some(entity) = entities.store.get(id) else {
        return;
    };
    let rot = entity.rot();
    let flags = entity.flags();
    let mut body = Body {
        pos: entity.pos(),
        velocity: entity.velocity(),
        y_rot: rot.y_rot,
        x_rot: rot.x_rot,
        on_ground: flags.contains(EntityFlags::ON_GROUND),
        horizontal_collision: false,
        fall_flying: flags.contains(EntityFlags::FALL_FLYING),
    };
    let Some(player) = entities.player_mut(id) else {
        return;
    };
    let sink = Arc::clone(&player.connection.sink);
    player
        .connection
        .movement
        .teleport(&mut body, pos, y_rot, x_rot, sink.as_ref());
    player.connection.movement.reset_position(body.pos);
    player.connection.movement.floating.reset_ticks();
    player.survival.teleported();
    if let Some(mut entity) = entities.store.get_mut(id) {
        entity.set_pos(body.pos);
        entity.set_rot(Rotation {
            y_rot: body.y_rot,
            x_rot: body.x_rot,
            y_head_rot: body.y_rot,
        });
        entity.set_old_pos();
        if !body.fall_flying {
            let v = body.velocity;
            entity.set_velocity(Vec3::new(v.x, 0.0, v.z));
            entity.set_flags(EntityFlags::ON_GROUND, true);
        }
    }
}

/// Unlocks a player after authentication, tells it `message` and sends it back to its saved
/// `quit_location` (in this world, or through `teleport_to_world` in another dimension).
#[allow(clippy::too_many_arguments, reason = "shared state and frame are separate parameters")]
pub(crate) fn complete_login(
    level: &mut Level,
    global: &Global,
    frame: &Arc<Frame>,
    id: EntityId,
    world: WorldId,
    uuid: u128,
    name: &str,
    message: &str,
) {
    let Some(player) = level.entities.player_mut(id) else {
        return;
    };
    player.connection.auth.locked = false;
    send_system(player.connection.sink.as_ref(), message);
    let Some(location) = frame.auth.get(name).and_then(|r| r.quit_location) else {
        return;
    };
    let Some(loc) = parse_quit_location(&location) else {
        return;
    };
    let target = global.world.dimensions.world(&loc.dimension).unwrap_or(world);
    if target == world {
        teleport_in_level(level, id, loc.pos, loc.yaw, loc.pitch);
    } else {
        let frame2 = Arc::clone(frame);
        let global_arc = Arc::clone(&frame.global);
        frame.run_in_world(
            world,
            Box::new(move |w: &mut crate::world::ServerWorld| {
                w.teleport_to_world(
                    &global_arc,
                    &frame2,
                    uuid,
                    target,
                    loc.pos,
                    Some((loc.yaw, loc.pitch)),
                    None,
                );
            }),
        );
    }
}

/// Handles `/register`, `/login`, `/changepassword` and `/authme` of a player before the
/// normal command dispatcher (so passwords never reach the command log). Returns `None` when
/// the command is not an auth command; `Some(kick)` when it was handled.
#[allow(clippy::too_many_lines, reason = "the auth command set of a player in one place")]
pub(crate) fn handle_player_command(
    level: &mut Level,
    global: &Global,
    frame: &Arc<Frame>,
    id: EntityId,
    world: WorldId,
    uuid: u128,
    command: &str,
) -> Option<Option<Component>> {
    if global.roster.online_mode {
        return None;
    }
    let text = command.trim_start_matches('/').trim();
    let mut parts = text.split_whitespace();
    let name = parts.next()?;
    let known = name.eq_ignore_ascii_case("login")
        || name.eq_ignore_ascii_case("register")
        || name.eq_ignore_ascii_case("changepassword")
        || name.eq_ignore_ascii_case("authme");
    if !known {
        return None;
    }
    let args: Vec<&str> = parts.collect();
    let ip = global
        .roster
        .players
        .snapshot()
        .into_iter()
        .find(|p| p.uuid.0 == uuid)
        .map(|p| p.ip)
        .unwrap_or_default();
    let (player_name, locked, sink) = {
        let player = level.entities.player(id)?;
        (
            player.profile.name.clone(),
            player.connection.auth.locked,
            Arc::clone(&player.connection.sink),
        )
    };
    let reply = |message: &str| send_system(sink.as_ref(), message);

    if name.eq_ignore_ascii_case("register") {
        if !locked {
            reply("Вы уже авторизованы");
        } else if frame.auth.has_account(&player_name) {
            reply("Аккаунт уже зарегистрирован, используйте /login <пароль>");
        } else {
            match args.as_slice() {
                [password, confirm] if !password.is_empty() && *password == *confirm => {
                    if frame.auth.register(&player_name, password, &ip) {
                        frame.auth.record_login(&player_name, &ip, now_secs());
                        frame.auth.set_online(&player_name);
                        complete_login(
                            level,
                            global,
                            frame,
                            id,
                            world,
                            uuid,
                            &player_name,
                            "Вы успешно зарегистрировались и вошли в игру",
                        );
                    } else {
                        reply("Не удалось зарегистрироваться");
                    }
                }
                [password, confirm] if !password.is_empty() && password != confirm => {
                    reply("Пароли не совпадают");
                }
                _ => reply("Использование: /register <пароль> <повтор>"),
            }
        }
        return Some(None);
    }

    if name.eq_ignore_ascii_case("login") {
        if !locked {
            reply("Вы уже авторизованы");
        } else {
            match args.as_slice() {
                [password] => {
                    if !frame.auth.has_account(&player_name) {
                        reply(
                            "У вас нет аккаунта. Зарегистрируйтесь: /register <пароль> <повтор>",
                        );
                    } else if !frame.auth.check_password(&player_name, password) {
                        reply("Неверный пароль");
                    } else {
                        frame.auth.record_login(&player_name, &ip, now_secs());
                        frame.auth.set_online(&player_name);
                        complete_login(
                            level,
                            global,
                            frame,
                            id,
                            world,
                            uuid,
                            &player_name,
                            "Вы успешно вошли в игру",
                        );
                    }
                }
                _ => reply("Использование: /login <пароль>"),
            }
        }
        return Some(None);
    }

    if name.eq_ignore_ascii_case("changepassword") {
        if locked {
            reply("Сначала войдите в игру: /login <пароль>");
        } else {
            match args.as_slice() {
                [old, new] => {
                    if frame.auth.change_password(&player_name, old, new) {
                        reply("Пароль успешно изменён");
                    } else {
                        reply("Неверный старый пароль");
                    }
                }
                _ => reply("Использование: /changepassword <старый> <новый>"),
            }
        }
        return Some(None);
    }

    // `/authme <unregister|forcelogin> <ник>`: operators only.
    if global.roster.access.op_level(uuid).is_none_or(|level| level == 0) {
        reply("У вас нет прав на эту команду");
        return Some(None);
    }
    let usage = "Использование: /authme <unregister|forcelogin> <ник>";
    let (Some(sub), Some(target)) = (args.first().copied(), args.get(1).copied()) else {
        reply(usage);
        return Some(None);
    };
    if sub.eq_ignore_ascii_case("unregister") {
        if !frame.auth.unregister(target) {
            reply(&format!("Игрок {target} не найден в базе данных"));
            return Some(None);
        }
        if let Some(entry) = global
            .roster
            .players
            .snapshot()
            .into_iter()
            .find(|p| p.name.eq_ignore_ascii_case(target))
        {
            let target_uuid = entry.uuid.0;
            frame.run_in_world(
                entry.world,
                Box::new(move |w: &mut crate::world::ServerWorld| {
                    let level = w.level_mut();
                    if let Some(target_id) = level.entities.player_by_uuid(target_uuid)
                        && let Some(player) = level.entities.player_mut(target_id)
                    {
                        player
                            .connection
                            .sink
                            .kick(Component::text("Ваш аккаунт был удалён администратором"));
                    }
                }),
            );
        }
        reply(&format!("Игрок {target} удалён из базы данных"));
        return Some(None);
    }
    if sub.eq_ignore_ascii_case("forcelogin") {
        let Some(entry) = global
            .roster
            .players
            .snapshot()
            .into_iter()
            .find(|p| p.name.eq_ignore_ascii_case(target))
        else {
            reply(&format!("Игрок {target} не в сети"));
            return Some(None);
        };
        frame
            .auth
            .record_login(&entry.name, &entry.ip, now_secs());
        frame.auth.set_online(&entry.name);
        let target_uuid = entry.uuid.0;
        let target_name = entry.name.clone();
        let target_world = entry.world;
        if target_world == world {
            if let Some(target_id) = level.entities.player_by_uuid(target_uuid) {
                complete_login(
                    level,
                    global,
                    frame,
                    target_id,
                    world,
                    target_uuid,
                    &target_name,
                    "Вы принудительно авторизованы администратором",
                );
            }
        } else {
            let frame2 = Arc::clone(frame);
            let global_arc = Arc::clone(&frame.global);
            let task_name = target_name.clone();
            frame.run_in_world(
                target_world,
                Box::new(move |w: &mut crate::world::ServerWorld| {
                    if let Some(target_id) = w.level_mut().entities.player_by_uuid(target_uuid) {
                        complete_login(
                            w.level_mut(),
                            &global_arc,
                            &frame2,
                            target_id,
                            target_world,
                            target_uuid,
                            &task_name,
                            "Вы принудительно авторизованы администратором",
                        );
                    }
                }),
            );
        }
        reply(&format!("Игрок {target_name} принудительно авторизован"));
        return Some(None);
    }
    reply(usage);
    Some(None)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hash_format_and_password_lifecycle() {
        let dir = std::env::temp_dir().join(format!("soulshale-auth-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let store = AuthStore::load(&dir);
        assert!(store.register("Steve", "first", "127.0.0.1"));
        assert!(!store.register("steve", "other", "127.0.0.1"));
        let record = store.get("STEVE").unwrap();
        assert!(record.password_hash.starts_with("$SHA$"));
        assert_eq!(record.password_hash.matches('$').count(), 3);
        assert!(store.check_password("steve", "first"));
        assert!(!store.check_password("steve", "wrong"));
        assert!(store.change_password("Steve", "first", "second"));
        assert!(!store.check_password("Steve", "first"));
        assert!(store.check_password("STEVE", "second"));
        assert!(store.record_login("steve", "10.0.0.2", 123));
        assert!(store.record_quit("steve", Some("1, 2, 3, 4, 5, minecraft:overworld".to_owned())));
        store.set_online("Steve");
        assert!(store.is_authorized_online("steve"));

        let reloaded = AuthStore::load(&dir);
        let record = reloaded.get("steve").unwrap();
        assert_eq!(record.last_ip, "10.0.0.2");
        assert_eq!(record.last_login, 123);
        assert_eq!(record.quit_location.as_deref(), Some("1, 2, 3, 4, 5, minecraft:overworld"));
        assert!(reloaded.check_password("steve", "second"));
        assert!(!reloaded.is_authorized_online("steve"));
        assert!(reloaded.unregister("STEVE"));
        assert!(!reloaded.has_account("steve"));
        let _ = std::fs::remove_dir_all(&dir);
    }
}
