//! Syntax of the AuthMe-like offline-mode commands: `register`, `login`, `changepassword`
//! and `authme`.
//!
//! The server handles these commands of players in `chat.rs` before the command dispatcher,
//! so passwords never reach the command log. The nodes here put the commands into the
//! command tree for tab completion and let other sources (console, command blocks, functions,
//! `/execute`) reach the same handlers.

use soulshale_command::{ArgumentType, Builder, Dispatcher, StringKind, argument, literal};

use super::{CommandId, level, suggest};

/// One password-like argument: a single word, not a signed message.
fn word(name: &str) -> Builder<CommandId> {
    argument(name, ArgumentType::String(StringKind::SingleWord))
}

/// `register`, `login`, `changepassword` and `authme` (offline mode only).
pub(super) fn register_authme(d: &mut Dispatcher<CommandId>) {
    d.register(
        literal("register").then(
            word("password")
                .executes(CommandId::Register)
                .then(word("confirm").executes(CommandId::Register)),
        ),
    );
    d.register(literal("login").then(word("password").executes(CommandId::Login)));
    d.register(
        literal("changepassword")
            .then(word("old").then(word("new").executes(CommandId::ChangePassword))),
    );
    // The root literals stay visible to every player for tab completion; the admin
    // subcommands are hidden from those below the level the chat handler requires.
    d.register(
        literal("authme")
            .then(
                literal("unregister").requires(level::MODERATORS).then(
                    word("target")
                        .suggests(suggest::ONLINE_PLAYERS)
                        .executes(CommandId::AuthMe(AuthMeOp::Unregister)),
                ),
            )
            .then(
                literal("forcelogin").requires(level::MODERATORS).then(
                    word("target")
                        .suggests(suggest::ONLINE_PLAYERS)
                        .executes(CommandId::AuthMe(AuthMeOp::Forcelogin)),
                ),
            ),
    );
}

/// What `/authme` does.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum AuthMeOp {
    /// `authme unregister <target>`: removes the account and kicks the player.
    Unregister,
    /// `authme forcelogin <target>`: marks the player as logged in.
    Forcelogin,
}
