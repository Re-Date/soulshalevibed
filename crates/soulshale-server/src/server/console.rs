//! The server's command entry points: the console, RCON and the control socket. Commands run
//! on the overworld between the ticks.

use std::sync::Arc;

use soulshale_protocol::text::Component;

use super::{Server, Worlds, lent};
use crate::commands::RconReply;
use crate::world::{ServerWorld, WorldId};

impl Server {
    /// A console command: `soulshale plugin reload <id>` here, everything else (also
    /// `soulshale reload config`) through the command tree on the overworld.
    pub(crate) fn run_console_command(&mut self, line: &str) {
        if let Some(message) = crate::skins::run_console_command(&self.frame, &self.global, line) {
            log::info!("{message}");
            return;
        }
        if let Some(message) = self.run_authme_command(line) {
            log::info!("{message}");
            return;
        }
        let command = crate::commands::command_text(line);
        if let Some(id) = command.strip_prefix("soulshale plugin reload ") {
            match self.global.plugin.plugins.reload(id.trim()) {
                Ok(()) => {}
                Err(e) => log::warn!("Reloading plugin {} failed: {e}", id.trim()),
            }
            return;
        }
        let global = Arc::clone(&self.global);
        let line = line.to_owned();
        self.run_on_overworld(move |w, others| {
            crate::commands::run_console_command(w, others, &global.parts(), &line);
        });
    }

    /// An RCON command (`DedicatedServer.runCommand`): run like a console command, its
    /// feedback (also of what runs in other worlds) goes to `reply`.
    pub(crate) fn run_rcon_command(&mut self, line: String, address: String, reply: RconReply) {
        let out = crate::commands::RconOutput::new(address);
        self.run_remote_command(line, out, reply);
    }

    /// An RCON command or one of the control socket ([`crate::control`]): its feedback goes to
    /// `reply`.
    pub(crate) fn run_remote_command(
        &mut self,
        line: String,
        out: crate::commands::RconOutput,
        reply: RconReply,
    ) {
        if let Some(message) = crate::skins::run_console_command(&self.frame, &self.global, &line)
        {
            out.push_message(&*self.frame, &Component::text(message));
            reply(out.answer());
            return;
        }
        if let Some(message) = self.run_authme_command(&line) {
            out.push_message(&*self.frame, &Component::text(message));
            reply(out.answer());
            return;
        }
        let global = Arc::clone(&self.global);
        self.run_on_overworld(move |w, others| {
            crate::commands::run_rcon_command(w, others, &global.parts(), &line, out, reply);
        });
    }

    /// `authme unregister <ник>` and `authme forcelogin <ник>` of the console, RCON and the
    /// control socket. Returns the reply when `line` is such a command (offline mode only).
    fn run_authme_command(&mut self, line: &str) -> Option<String> {
        if self.global.roster.online_mode {
            return None;
        }
        let command = crate::commands::command_text(line);
        let mut parts = command.split_whitespace();
        let name = parts.next()?;
        if !name.eq_ignore_ascii_case("authme") {
            return None;
        }
        let usage = "Использование: authme <unregister|forcelogin> <ник>".to_owned();
        let Some(sub) = parts.next() else {
            return Some(usage);
        };
        let Some(target) = parts.next() else {
            return Some(usage);
        };
        if sub.eq_ignore_ascii_case("unregister") {
            if !self.frame.auth.unregister(target) {
                return Some(format!("Игрок {target} не найден в базе данных"));
            }
            if let Some(entry) = self
                .global
                .roster
                .players
                .snapshot()
                .into_iter()
                .find(|p| p.name.eq_ignore_ascii_case(target))
            {
                let target_uuid = entry.uuid.0;
                self.run_in_world(
                    entry.world,
                    Box::new(move |w: &mut ServerWorld| {
                        let level = w.level_mut();
                        if let Some(id) = level.entities.player_by_uuid(target_uuid)
                            && let Some(player) = level.entities.player_mut(id)
                        {
                            player
                                .connection
                                .sink
                                .kick(Component::text("Ваш аккаунт был удалён администратором"));
                        }
                    }),
                );
            }
            return Some(format!("Игрок {target} удалён из базы данных"));
        }
        if sub.eq_ignore_ascii_case("forcelogin") {
            let Some(entry) = self
                .global
                .roster
                .players
                .snapshot()
                .into_iter()
                .find(|p| p.name.eq_ignore_ascii_case(target))
            else {
                return Some(format!("Игрок {target} не в сети"));
            };
            self.frame
                .auth
                .record_login(&entry.name, &entry.ip, soulshale_platform::time::wall()
                    .duration_since(soulshale_platform::time::UNIX_EPOCH)
                    .map_or(0, |d| d.as_secs()));
            self.frame.auth.set_online(&entry.name);
            let target_uuid = entry.uuid.0;
            let target_name = entry.name.clone();
            let target_world = entry.world;
            let frame = Arc::clone(&self.frame);
            let global = Arc::clone(&self.global);
            let task_name = target_name.clone();
            self.run_in_world(
                target_world,
                Box::new(move |w: &mut ServerWorld| {
                    if let Some(id) = w.level_mut().entities.player_by_uuid(target_uuid) {
                        crate::auth::complete_login(
                            w.level_mut(),
                            &global,
                            &frame,
                            id,
                            target_world,
                            target_uuid,
                            &task_name,
                            "Вы принудительно авторизованы администратором",
                        );
                    }
                }),
            );
            return Some(format!("Игрок {target_name} принудительно авторизован"));
        }
        Some(usage)
    }

    /// Runs `task` on the overworld now with the other worlds' levels at hand, like Vanilla
    /// runs console input between the ticks with every level: in sequential mode directly, in
    /// parallel mode with the worlds their threads lend meanwhile (no world ticks in the
    /// global phases). Else (no overworld at hand) as a task of the overworld's thread without
    /// them.
    pub(super) fn run_on_overworld(
        &mut self,
        task: impl FnOnce(&mut ServerWorld, crate::commands::OtherLevels<'_>) + Send + 'static,
    ) {
        match &mut self.worlds {
            Worlds::Sequential(worlds) => {
                if let Some((Some(overworld), rest)) = worlds.split_first_mut() {
                    let others = std::iter::once(None)
                        .chain(
                            rest.iter_mut()
                                .map(|w| w.as_mut().map(ServerWorld::level_mut)),
                        )
                        .collect();
                    task(overworld, others);
                    return;
                }
            }
            Worlds::Parallel(_) => {
                use soulshale_plugin_host::GlobalWorlds;
                let mut lent = lent::LentWorlds::new(self);
                lent.lend();
                if let Some((overworld, others)) = lent.overworld_and_others() {
                    task(overworld, others);
                    return;
                }
            }
        }
        self.run_in_world(
            WorldId(0),
            Box::new(move |w: &mut ServerWorld| task(w, Vec::new())),
        );
    }
}
