//! Parsing of our commands: Vanilla's results and errors (from captures of a 26.3 server),
//! `/help` output and abuse cases (SEC-04, SEC-11).

use soulshale_command::{CommandError, Dispatcher, Parsed, Source};
use soulshale_command_exec::syntax::{self, CommandId};

struct Level(u8);

impl Source for Level {
    fn permission_level(&self) -> u8 {
        self.0
    }

    fn online_player_names(&self) -> Vec<String> {
        vec!["Alice".into(), "Bob".into()]
    }

    fn resource_exists(&self, registry: &str, id: &str) -> bool {
        registry != "minecraft:timeline" || id == "minecraft:day"
    }
}

fn parse(
    d: &Dispatcher<CommandId>,
    input: &str,
    level: u8,
) -> Result<Parsed<CommandId>, CommandError> {
    d.parse_command(input, &Level(level))
}

fn command(input: &str) -> Option<CommandId> {
    parse(&syntax::dispatcher(), input, 4)
        .ok()
        .map(|p| p.command)
}

fn error(input: &str, level: u8) -> Option<(&'static str, Option<usize>)> {
    parse(&syntax::dispatcher(), input, level)
        .err()
        .map(|e| (e.key, e.cursor))
}

#[test]
fn commands_resolve_like_vanilla() {
    use soulshale_command_exec::syntax::{DataPackOp, PackPosition};
    assert_eq!(command("gamemode creative"), Some(CommandId::GameModeSelf));
    assert_eq!(
        command("gamemode survival Bob"),
        Some(CommandId::GameModeTargets)
    );
    assert_eq!(
        command("tp Bob Alice"),
        Some(CommandId::TeleportTargetsToEntity)
    );
    assert_eq!(command("tp 1 2 3"), Some(CommandId::TeleportToLocation));
    assert_eq!(command("tp nobody"), Some(CommandId::TeleportToEntity));
    assert_eq!(
        command("teleport @s ~ ~1 ~ 90 0"),
        Some(CommandId::TeleportTargetsToLocation)
    );
    assert_eq!(
        command("tp @p ~ ~ ~ facing 0 0 0"),
        Some(CommandId::TeleportTargetsToLocation)
    );
    assert_eq!(
        command("tp @e[limit=1,sort=nearest] 0 5 0"),
        Some(CommandId::TeleportTargetsToLocation)
    );
    assert_eq!(
        command("time query gametime"),
        Some(CommandId::TimeQueryGameTime)
    );
    assert_eq!(
        command("time query day"),
        Some(CommandId::TimeQueryTimeline)
    );
    assert_eq!(command("time set 1d"), Some(CommandId::TimeSet));
    assert_eq!(command("whitelist add Bob"), Some(CommandId::WhitelistAdd));
    assert_eq!(command("kick Bob Bye bye"), Some(CommandId::Kick));
    assert_eq!(command("list uuids"), Some(CommandId::ListUuids));
    assert_eq!(command("help gamemode"), Some(CommandId::HelpCommand));
    assert_eq!(
        command("datapack enable \"file/a b\" before vanilla"),
        Some(CommandId::DataPack(DataPackOp::Enable(
            PackPosition::Before
        )))
    );
    assert_eq!(
        command("datapack list available"),
        Some(CommandId::DataPack(DataPackOp::ListAvailable))
    );
    assert_eq!(
        command("datapack create x \"Hi\""),
        Some(CommandId::DataPack(DataPackOp::Create))
    );
    assert_eq!(command("reload"), Some(CommandId::Reload));
    assert_eq!(
        error("datapack create x \"Hi\"", 3).map(|e| e.0),
        Some("command.unknown.argument")
    );
    assert_eq!(command("stop"), Some(CommandId::Stop));
    assert_eq!(command("save-all"), Some(CommandId::SaveAll));
    assert_eq!(command("save-all flush"), Some(CommandId::SaveAllFlush));
    assert_eq!(command("save-off"), Some(CommandId::SaveOff));
    assert_eq!(command("save-on"), Some(CommandId::SaveOn));
}

#[test]
fn redirects_carry_arguments_and_signable_messages() {
    let d = syntax::dispatcher();
    let p = parse(&d, "tell Bob psst now", 0).expect("tell");
    assert_eq!(p.command, CommandId::Msg);
    assert!(p.args.selector("targets").is_some());
    assert_eq!(
        p.args.message("message").map(|m| m.text.as_str()),
        Some("psst now")
    );
    assert_eq!(p.signable, [("message".to_owned(), "psst now".to_owned())]);
    let p = parse(&d, "time set 1d", 4).expect("time");
    assert_eq!(p.args.time("time"), Some(&24000));
    assert_eq!(
        p.signable,
        [] as [(std::string::String, std::string::String); 0]
    );
}

#[test]
fn errors_like_vanilla() {
    assert_eq!(error("foo", 4), Some(("command.unknown.command", Some(0))));
    assert_eq!(
        error("gamemode", 4),
        Some(("command.unknown.command", Some(8)))
    );
    assert_eq!(
        error("time query", 4),
        Some(("command.unknown.command", Some(10)))
    );
    assert_eq!(error("say", 4), Some(("command.unknown.command", Some(3))));
    assert_eq!(
        error("say no", 0),
        Some(("command.unknown.command", Some(0)))
    );
    assert_eq!(
        error("gamemode creative", 0),
        Some(("command.unknown.command", Some(0)))
    );
    assert_eq!(
        error("time query daytime", 4),
        Some(("argument.resource.not_found", Some(18)))
    );
    assert_eq!(
        error("gamemode nope", 4),
        Some(("argument.gamemode.invalid", Some(13)))
    );
    assert_eq!(
        error("msg @a hi", 0),
        Some(("argument.entity.selector.not_allowed", Some(4)))
    );
    assert_eq!(
        error("tp @e[limit=0] 1 2 3", 4),
        Some(("command.unknown.argument", Some(3)))
    );
    assert_eq!(
        error("gamemode creative @e[limit=0]", 4),
        Some(("argument.entity.options.limit.toosmall", Some(27)))
    );
    assert_eq!(
        error("gamemode creative @e", 4),
        Some(("argument.player.entities", Some(0)))
    );
}

/// The `/gamerule` line of the operator help: every rule, short and namespaced.
const GAMERULE_HELP: &str = concat!(
    "/gamerule (mob_griefing|minecraft:mob_griefing|tnt_explosion_drop_decay|",
    "minecraft:tnt_explosion_drop_decay|fire_damage|minecraft:fire_damage|",
    "immediate_respawn|minecraft:immediate_respawn|fall_damage|minecraft:fall_damage|",
    "limited_crafting|minecraft:limited_crafting|respawn_radius|",
    "minecraft:respawn_radius|mob_drops|minecraft:mob_drops|spawn_mobs|",
    "minecraft:spawn_mobs|locator_bar|minecraft:locator_bar|spawn_patrols|",
    "minecraft:spawn_patrols|tnt_explodes|minecraft:tnt_explodes|",
    "fire_spread_radius_around_player|minecraft:fire_spread_radius_around_player|",
    "advance_time|minecraft:advance_time|max_block_modifications|",
    "minecraft:max_block_modifications|pvp|minecraft:pvp|mob_explosion_drop_decay|",
    "minecraft:mob_explosion_drop_decay|block_explosion_drop_decay|",
    "minecraft:block_explosion_drop_decay|block_drops|minecraft:block_drops|",
    "max_command_forks|minecraft:max_command_forks|freeze_damage|",
    "minecraft:freeze_damage|player_movement_check|minecraft:player_movement_check|",
    "universal_anger|minecraft:universal_anger|advance_weather|",
    "minecraft:advance_weather|drowning_damage|minecraft:drowning_damage|",
    "spread_vines|minecraft:spread_vines|spectators_generate_chunks|",
    "minecraft:spectators_generate_chunks|spawn_wardens|minecraft:spawn_wardens|",
    "projectiles_can_break_blocks|minecraft:projectiles_can_break_blocks|",
    "show_death_messages|minecraft:show_death_messages|raids|minecraft:raids|",
    "max_entity_cramming|minecraft:max_entity_cramming|ender_pearls_vanish_on_death|",
    "minecraft:ender_pearls_vanish_on_death|water_source_conversion|",
    "minecraft:water_source_conversion|command_block_output|",
    "minecraft:command_block_output|reduced_debug_info|minecraft:reduced_debug_info|",
    "entity_drops|minecraft:entity_drops|natural_health_regeneration|",
    "minecraft:natural_health_regeneration|max_command_sequence_length|",
    "minecraft:max_command_sequence_length|spawn_phantoms|minecraft:spawn_phantoms|",
    "max_snow_accumulation_height|minecraft:max_snow_accumulation_height|",
    "spawner_blocks_work|minecraft:spawner_blocks_work|elytra_movement_check|",
    "minecraft:elytra_movement_check|log_admin_commands|minecraft:log_admin_commands|",
    "command_blocks_work|minecraft:command_blocks_work|",
    "players_nether_portal_default_delay|",
    "minecraft:players_nether_portal_default_delay|lava_source_conversion|",
    "minecraft:lava_source_conversion|forgive_dead_players|",
    "minecraft:forgive_dead_players|players_nether_portal_creative_delay|",
    "minecraft:players_nether_portal_creative_delay|random_tick_speed|",
    "minecraft:random_tick_speed|spawn_wandering_traders|",
    "minecraft:spawn_wandering_traders|show_advancement_messages|",
    "minecraft:show_advancement_messages|players_sleeping_percentage|",
    "minecraft:players_sleeping_percentage|allow_entering_nether_using_portals|",
    "minecraft:allow_entering_nether_using_portals|global_sound_events|",
    "minecraft:global_sound_events|send_command_feedback|",
    "minecraft:send_command_feedback|keep_inventory|minecraft:keep_inventory|",
    "spawn_monsters|minecraft:spawn_monsters)",
);

#[test]
fn help_lines_like_vanilla() {
    let d = syntax::dispatcher();
    let op = d.help_lines(None, &Level(4)).expect("help");
    assert_eq!(
        op,
        [
            "/advancement (grant|revoke)",
            "/attribute <target> <attribute> (get|base|modifier)",
            "/execute (run|if|unless|as|at|store|positioned|rotated|facing|align|anchored|in|summon|on)",
            "/bossbar (add|remove|list|set|get)",
            "/clear [<targets>]",
            "/clone (<begin>|from)",
            "/compute (default|block|entity)",
            "/damage <target> <amount> [<damageType>]",
            "/data (merge|get|remove|modify)",
            "/datapack (enable|disable|list|create)",
            "/debug (start|stop|function)",
            "/defaultgamemode <gamemode>",
            "/dialog (show|clear)",
            "/difficulty [peaceful|easy|normal|hard]",
            "/effect (clear|give)",
            "/me <action>",
            "/enchant <targets> <enchantment> [<level>]",
            "/experience (add|set|query)",
            "/xp -> experience",
            "/fill <from> <to> <block> [outline|hollow|destroy|strict|replace|keep]",
            "/fillbiome <from> <to> <biome> [replace]",
            "/forceload (add|remove|query)",
            "/function <name> [<arguments>|with]",
            "/gamemode <gamemode> [<target>]",
            GAMERULE_HELP,
            "/give <targets> <item> [<count>]",
            "/help [<command>]",
            "/item (replace|fill|override|modify)",
            "/kick <targets> [<reason>]",
            "/kill [<targets>]",
            "/list [uuids]",
            "/locate (structure|biome|poi)",
            "/loot (replace|insert|give|spawn)",
            "/msg <targets> <message>",
            "/tell -> msg",
            "/w -> msg",
            "/swing [<targets>]",
            "/particle <name> [<pos>]",
            "/place (feature|jigsaw|structure|template)",
            "/playsound <sound> [master|music|record|weather|block|hostile|neutral|player|ambient|voice|ui]",
            "/posteffect (add|clear|list|remove)",
            "/random (value|roll|reset)",
            "/reload",
            "/recipe (give|take)",
            "/fetchprofile (name|id|entity)",
            "/return (<value>|fail|run)",
            "/ride <target> (mount|dismount)",
            "/rotate <target> (<rotation>|facing)",
            "/say <message>",
            "/schedule (function|clear)",
            "/scoreboard (objectives|players)",
            "/seed",
            "/version",
            "/setblock <pos> <block> [destroy|keep|replace|strict]",
            "/spawnpoint [<targets>]",
            "/setworldspawn [<pos>]",
            "/spectate [<target>]",
            "/spreadplayers <center> <spreadDistance> <maxRange> (<respectTeams>|under)",
            "/stopsound <targets> [*|master|music|record|weather|block|hostile|neutral|player|ambient|voice|ui]",
            "/stopwatch (create|query|restart|remove)",
            "/summon <entity> [<pos>]",
            "/tag <targets> (add|remove|list)",
            "/team (list|add|remove|empty|join|leave|modify)",
            "/teammsg <message>",
            "/tm -> teammsg",
            "/teleport (<location>|<destination>|<targets>)",
            "/tp -> teleport",
            "/tellraw <targets> <message>",
            concat!(
                "/test (run|runmultiple|runthese|runclosest|runthat|runfailed|verify|locate|",
                "resetclosest|resetthese|resetthat|clearthat|clearthese|clearall|stop|pos|create)",
            ),
            "/tick (query|rate|step|sprint|unfreeze|freeze)",
            "/time (set|add|pause|resume|rate|query|of)",
            "/title <targets> (clear|reset|title|subtitle|actionbar|times)",
            "/trigger <objective> [add|set]",
            "/waypoint (list|modify)",
            "/weather (clear|rain|thunder)",
            "/worldborder (add|set|center|damage|get|warning)",
            "/jfr (start|stop)",
            "/ban-ip <target> [<reason>]",
            "/banlist [ips|players]",
            "/ban <targets> [<reason>]",
            "/deop <targets>",
            "/op <targets>",
            "/pardon <targets>",
            "/pardon-ip <target>",
            "/perf (start|stop)",
            "/save-all [flush]",
            "/save-off",
            "/save-on",
            "/setidletimeout <minutes>",
            "/stop",
            "/transfer <hostname> [<port>]",
            "/whitelist (on|off|list|add|remove|reload)",
        ]
    );
    let player = d.help_lines(None, &Level(0)).expect("help");
    assert_eq!(
        player,
        [
            "/me <action>",
            "/help [<command>]",
            "/list [uuids]",
            "/msg <targets> <message>",
            "/tell -> msg",
            "/w -> msg",
            "/random (value|roll)",
            "/teammsg <message>",
            "/tm -> teammsg",
            "/trigger <objective> [add|set]",
        ]
    );
    let gamemode = d
        .help_lines(Some("gamemode"), &Level(4))
        .expect("help gamemode");
    assert_eq!(gamemode, ["/gamemode <gamemode> [<target>]"]);
    assert_eq!(
        d.help_lines(Some("tp"), &Level(4)).expect("help tp"),
        [] as [std::string::String; 0]
    );
    assert!(d.help_lines(Some("nothing"), &Level(4)).is_err());
}

#[test]
fn hostile_input_fails_cleanly() {
    let d = syntax::dispatcher();
    let deep_nbt = format!("tp @e[nbt={}] 0 0 0", "{a:".repeat(50_000));
    assert!(parse(&d, &deep_nbt, 4).is_err());
    let nested = format!("tp @e[{}", "[".repeat(50_000));
    assert!(parse(&d, &nested, 4).is_err());
    let long = format!("msg Bob {}", "x".repeat(40_000));
    assert!(parse(&d, &long, 4).is_err());
    let long_message = format!("say {}", "x".repeat(300));
    assert_eq!(
        parse(&d, &long_message, 4).err().map(|e| e.key),
        Some("argument.message.too_long")
    );
    assert!(parse(&d, "tp 99999999999999999999 0 0", 4).is_ok());
    assert!(parse(&d, "time add 99999999999999999999999d", 4).is_ok());
    assert!(parse(&d, "kick \"unterminated", 4).is_err());
    assert!(parse(&d, "msg Bob \u{1F600}\u{0}\u{7}", 0).is_ok());
    assert_eq!(
        d.suggest(&format!("/tp @e[nbt={}", "{a:".repeat(50_000)), &Level(4))
            .list,
        [] as [soulshale_command::Suggestion; 0]
    );
    // Suggestions for operator commands are not even parsed for players (SEC-11).
    let selector_spam = format!("/tp @e[{}", "tag=a,".repeat(10_000));
    assert_eq!(
        d.suggest(&selector_spam, &Level(0)).list,
        [] as [soulshale_command::Suggestion; 0]
    );
}

/// Brigadier reads a child only with two characters left (`canRead(2)`), so a lone trailing
/// space stays unread and `finishParsing` rejects the line; only a greedy argument at the end
/// (a message, a greedy string) takes it.
#[test]
fn trailing_whitespace_is_rejected_like_vanilla() {
    for input in [
        "summon minecraft:oak_boat 1 2 3",
        "summon minecraft:oak_boat ~ ~1 ~",
        "summon minecraft:oak_boat 1 2 3 {Invulnerable:1b}",
        "summon minecraft:pig",
        "tp 1 2 3",
        "tp Bob Alice",
        "teleport @s ~ ~1 ~ 90 0",
        "gamemode creative",
        "gamemode survival Bob",
        "time set 1d",
        "time query gametime",
        "setblock 1 2 3 minecraft:stone",
        "setblock 1 2 3 minecraft:chest[facing=north]{Items:[]}",
        "fill 0 1 0 3 1 3 stone",
        "give @s minecraft:stone 3",
        "give @s minecraft:diamond_sword[minecraft:damage=3]",
        "kill @e[type=minecraft:pig,limit=1]",
        "effect give @s minecraft:speed 10 1 true",
        "data merge entity @s {Invulnerable:1b}",
        "data get entity @s Pos[0]",
        "scoreboard objectives add a dummy",
        "scoreboard players set Bob a 3",
        "gamerule random_tick_speed 0",
        "execute as @s at @s run summon minecraft:pig ~ ~ ~",
        "execute if block 1 2 3 minecraft:stone",
        "execute positioned 1 2 3 rotated 0 0 run tp @s ~ ~ ~",
        "weather clear 100",
        "difficulty hard",
        "particle minecraft:flame 1 2 3",
        "playsound minecraft:block.note_block.harp master @a 1 2 3",
        "ride @s mount @e[limit=1]",
        "ride @s dismount",
        "damage @s 2 minecraft:generic",
        "clear @s minecraft:stone 0",
        "list uuids",
        "reload",
    ] {
        assert!(command(input).is_some(), "{input} should parse");
        let spaced = format!("{input} ");
        assert!(
            command(&spaced).is_none(),
            "{spaced:?} should be rejected for its trailing space"
        );
    }
    // A greedy argument at the end takes the space, like in Vanilla.
    for input in ["say hi ", "kick Bob Bye bye ", "me waves "] {
        assert!(command(input).is_some(), "{input:?} should parse");
    }
}

/// The AuthMe-like and skin commands are in the server's tree (offline mode for the AuthMe
/// ones) with the same permissions and subcommands as their chat handlers.
#[test]
fn auth_and_skin_commands_are_in_the_tree() {
    use soulshale_command::{Args, SuggestionsBuilder};
    use soulshale_command_exec::syntax::{
        AuthMeOp, ServerCommands, SkinOp, register_server, suggest,
    };

    /// A source that suggests the online players for the server's player-name provider.
    struct Players;

    impl Source for Players {
        fn permission_level(&self) -> u8 {
            2
        }

        fn online_player_names(&self) -> Vec<String> {
            vec!["Alice".into(), "Bob".into()]
        }

        fn suggest_custom(
            &self,
            provider: &str,
            _args: &Args,
            builder: &mut SuggestionsBuilder<'_>,
        ) {
            if provider == suggest::ONLINE_PLAYERS {
                builder.suggest_matching(["Alice", "Bob"]);
            }
        }
    }

    fn offline() -> Dispatcher<CommandId> {
        let mut d = Dispatcher::new();
        register_server(
            &mut d,
            ServerCommands {
                auth: true,
                ..ServerCommands::default()
            },
        );
        d
    }

    fn texts(d: &Dispatcher<CommandId>, input: &str, source: &dyn Source) -> Vec<String> {
        d.suggest(input, source)
            .list
            .into_iter()
            .map(|s| s.text)
            .collect()
    }

    let d = offline();
    // Root completion: all six custom commands are there for every player; the admin
    // subcommands are only completed for those who may use them.
    let op = Level(2);
    let player = Level(0);
    for source in [&op as &dyn Source, &player as &dyn Source] {
        let roots = texts(&d, "/", source);
        for name in [
            "login",
            "register",
            "changepassword",
            "authme",
            "skin",
            "skins",
        ] {
            assert!(roots.iter().any(|r| r == name), "/{name} missing from {roots:?}");
        }
    }
    assert!(texts(&d, "/log", &player).contains(&"login".to_owned()));
    assert!(texts(&d, "/reg", &player).contains(&"register".to_owned()));
    assert!(texts(&d, "/cha", &player).contains(&"changepassword".to_owned()));
    assert!(texts(&d, "/ski", &player).contains(&"skin".to_owned()));
    assert!(texts(&d, "/sk", &player).contains(&"skins".to_owned()));

    // Subcommands and their permissions.
    assert_eq!(
        texts(&d, "/skin ", &player),
        ["clear", "help", "info", "set"]
    );
    assert_eq!(
        texts(&d, "/skin ", &op),
        ["clear", "help", "info", "list", "set"]
    );
    assert_eq!(texts(&d, "/skins ", &op), ["clear", "info", "list", "set"]);
    assert_eq!(texts(&d, "/authme ", &op), ["forcelogin", "unregister"]);
    assert!(texts(&d, "/authme ", &player).is_empty());
    assert_eq!(
        texts(&d, "/authme unregister ", &Players),
        ["Alice", "Bob"]
    );
    assert_eq!(texts(&d, "/skin set ", &Players), ["Alice", "Bob"]);
    assert_eq!(texts(&d, "/skin clear ", &op), [] as [String; 0]);
    assert_eq!(texts(&d, "/skins clear ", &Players), ["Alice", "Bob"]);

    // Parsing: the tree reaches the same operations as the chat handlers.
    let parse = |input: &str, source: &dyn Source| d.parse_command(input, source);
    let p = parse("register hunter2 hunter2", &player).expect("register");
    assert_eq!(p.command, CommandId::Register);
    assert_eq!(p.args.string("password").map(String::as_str), Some("hunter2"));
    assert_eq!(p.args.string("confirm").map(String::as_str), Some("hunter2"));
    assert_eq!(
        parse("login hunter2", &player).map(|p| p.command),
        Ok(CommandId::Login)
    );
    assert_eq!(
        parse("changepassword old new", &player).map(|p| p.command),
        Ok(CommandId::ChangePassword)
    );
    assert_eq!(
        parse("authme forcelogin Alice", &op).map(|p| p.command),
        Ok(CommandId::AuthMe(AuthMeOp::Forcelogin))
    );
    assert!(parse("authme unregister Alice", &player).is_err());
    assert_eq!(
        parse("skin set Notch", &player).map(|p| p.command),
        Ok(CommandId::Skin(SkinOp::SetSelf))
    );
    assert!(parse("skin set Alice Notch", &player).is_err());
    assert_eq!(
        parse("skin set Alice Notch", &op).map(|p| p.command),
        Ok(CommandId::Skin(SkinOp::SetOther))
    );
    assert_eq!(
        parse("skins clear Alice", &op).map(|p| p.command),
        Ok(CommandId::Skin(SkinOp::ClearOther))
    );
    assert!(parse("skins list", &player).is_err());
    assert_eq!(
        parse("skin clear", &player).map(|p| p.command),
        Ok(CommandId::Skin(SkinOp::ClearSelf))
    );

    // In online mode the AuthMe commands are not in the tree at all.
    let mut online = Dispatcher::new();
    register_server(&mut online, ServerCommands::default());
    let roots = texts(&online, "/", &Level(4));
    for name in ["login", "register", "changepassword", "authme"] {
        assert!(!roots.iter().any(|r| r == name), "/{name} in online mode");
    }
    assert!(roots.iter().any(|r| r == "skin"));
}

/// `build_dispatcher` puts the AuthMe commands into the server's tree only when
/// `online-mode` is off, and the skin commands always.
#[test]
fn server_dispatcher_auth_commands_follow_online_mode() {
    let build = |online_mode: bool| {
        let mut properties = soulshale_config::ServerProperties::default();
        properties.online_mode = online_mode;
        let config = soulshale_config::Config::from_parts(
            properties,
            soulshale_config::toml::Table::new(),
            &soulshale_config::EnvOverrides::default(),
        )
        .expect("default configuration");
        soulshale_command_exec::build_dispatcher(
            soulshale_command::limits::Limits::default(),
            &config,
        )
    };
    let roots = |d: &Dispatcher<CommandId>| -> Vec<String> {
        d.suggest("/", &Level(4))
            .list
            .into_iter()
            .map(|s| s.text)
            .collect()
    };
    let offline = roots(&build(false));
    for name in [
        "login",
        "register",
        "changepassword",
        "authme",
        "skin",
        "skins",
    ] {
        assert!(offline.iter().any(|r| r == name), "/{name} missing in offline mode");
    }
    let online = roots(&build(true));
    for name in ["login", "register", "changepassword", "authme"] {
        assert!(!online.iter().any(|r| r == name), "/{name} in online mode");
    }
    for name in ["skin", "skins"] {
        assert!(online.iter().any(|r| r == name), "/{name} missing in online mode");
    }
}
