//! Syntax of the SkinsRestorer-like commands: `skin` and its operator alias `skins`.
//!
//! The server handles these commands of players in `chat.rs` before the command dispatcher.
//! The nodes here put the commands into the command tree for tab completion and let other
//! sources (console, command blocks, functions, `/execute`) reach the same handlers.

use soulshale_command::{ArgumentType, Builder, Dispatcher, StringKind, argument, literal};

use super::{CommandId, level, suggest};

/// A player name or skin URL argument.
fn word(name: &str) -> Builder<CommandId> {
    argument(name, ArgumentType::String(StringKind::SingleWord)).suggests(suggest::ONLINE_PLAYERS)
}

/// `skin [set <skin> [<source>] | clear [<target>] | info [<target>] | list | help]` and the
/// operator alias `skins` with the same operations. The target forms and `list` need the
/// game-master level (2), as in the chat handler.
pub(super) fn register_skins(d: &mut Dispatcher<CommandId>) {
    d.register(
        literal("skin")
            .then(literal("help").executes(CommandId::Skin(SkinOp::Help)))
            .then(
                literal("set").then(
                    word("skin")
                        .executes(CommandId::Skin(SkinOp::SetSelf))
                        .then(
                            word("source")
                                .requires(level::GAMEMASTERS)
                                .executes(CommandId::Skin(SkinOp::SetOther)),
                        ),
                ),
            )
            .then(
                literal("clear")
                    .executes(CommandId::Skin(SkinOp::ClearSelf))
                    .then(
                        word("target")
                            .requires(level::GAMEMASTERS)
                            .executes(CommandId::Skin(SkinOp::ClearOther)),
                    ),
            )
            .then(
                literal("info")
                    .executes(CommandId::Skin(SkinOp::InfoSelf))
                    .then(
                        word("target")
                            .requires(level::GAMEMASTERS)
                            .executes(CommandId::Skin(SkinOp::InfoOther)),
                    ),
            )
            .then(
                literal("list")
                    .requires(level::GAMEMASTERS)
                    .executes(CommandId::Skin(SkinOp::List)),
            ),
    );
    // The root literal stays visible to every player for tab completion; the operator
    // subcommands need the game-master level, as in the chat handler.
    d.register(
        literal("skins")
            .then(
                literal("list")
                    .requires(level::GAMEMASTERS)
                    .executes(CommandId::Skin(SkinOp::List)),
            )
            .then(
                literal("clear").requires(level::GAMEMASTERS).then(
                    word("target").executes(CommandId::Skin(SkinOp::ClearOther)),
                ),
            )
            .then(
                literal("set").requires(level::GAMEMASTERS).then(
                    word("target").then(
                        word("source").executes(CommandId::Skin(SkinOp::SetOther)),
                    ),
                ),
            )
            .then(
                literal("info").requires(level::GAMEMASTERS).then(
                    word("target").executes(CommandId::Skin(SkinOp::InfoOther)),
                ),
            ),
    );
}

/// What a `/skin` or `/skins` node does.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum SkinOp {
    /// `/skin help`: the player's skin and usage.
    Help,
    /// `/skin set <skin>`: sets the player's own skin.
    SetSelf,
    /// `/skin set <target> <source>` or `/skins set <target> <source>`.
    SetOther,
    /// `/skin clear`: resets the player's own skin.
    ClearSelf,
    /// `/skin clear <target>` or `/skins clear <target>`.
    ClearOther,
    /// `/skin info`: shows the player's own skin.
    InfoSelf,
    /// `/skin info <target>` or `/skins info <target>`.
    InfoOther,
    /// `/skin list` or `/skins list`.
    List,
}
