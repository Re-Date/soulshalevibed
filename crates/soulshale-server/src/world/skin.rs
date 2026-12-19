//! Changing an online player's skin (`/skin`): the player's profile properties, its tab list
//! entry again for everyone, the entity again for its viewers and its own client refreshed.

use std::sync::Arc;

use soulshale_base::math::pack_degrees;
use soulshale_game::player::{self, ProfileProperty, encode_update};
use soulshale_world::entity::EntityId;
use soulshale_world::tracking::{EntityUpdate, Message};

use super::ServerWorld;
use crate::frame::Frame;
use crate::global::Global;
use crate::player_list::Uuid;

impl ServerWorld {
    /// Replaces the player's profile properties (`textures` carries the skin) and shows the
    /// change: everyone gets its tab list entry again, the players that see it see it spawn
    /// again, and its own client is refreshed. False when the player is not in this world.
    pub(crate) fn set_player_skin(
        &mut self,
        global: &Global,
        frame: &Arc<Frame>,
        player: u128,
        property: Option<ProfileProperty>,
    ) -> bool {
        let Some(id) = self.level.entities.player_by_uuid(player) else {
            return false;
        };
        let Some(data) = self.level.entities.player_mut(id) else {
            return false;
        };
        data.profile.properties.retain(|p| p.name != "textures");
        if let Some(property) = property {
            data.profile.properties.push(property);
        }
        let profile = data.profile.clone();
        global
            .roster
            .players
            .update_info(Uuid(player), |e| e.profile = profile);
        resend_info(global, player);
        respawn_for_viewers(self, id);
        self.refresh_player(global, frame, player, true);
        true
    }
}

/// Sends every online player the player's tab list entry again (`PlayerInfoRemove` and the
/// add), so clients reload its skin.
fn resend_info(global: &Global, player: u128) {
    let Some(entry) = global
        .roster
        .players
        .info_entries()
        .into_iter()
        .find(|e| e.uuid == player)
    else {
        return;
    };
    let remove = player::player_info_remove(player);
    let add = player::player_info_add([&entry]);
    for other in global.roster.players.snapshot() {
        other.sink.send(&remove);
        other.sink.send(&add);
    }
}

/// The other players that see the player see it spawn again with the new skin.
fn respawn_for_viewers(w: &mut ServerWorld, id: EntityId) {
    let viewers = w.seen_by(id).to_vec();
    let entities = w.entities();
    let Some(e) = entities.store.get(id) else {
        return;
    };
    let rot = e.rot();
    let spawn = Message::unaddressed(
        id,
        e.network_id(),
        EntityUpdate::Spawn {
            kind: e.kind(),
            uuid: e.uuid(),
            pos: e.pos(),
            velocity: e.velocity(),
            y_rot: pack_degrees(rot.y_rot),
            x_rot: pack_degrees(rot.x_rot),
            y_head_rot: pack_degrees(rot.y_head_rot),
        },
    );
    let remove = Message::unaddressed(id, e.network_id(), EntityUpdate::Remove);
    let packets: Vec<_> = [remove, spawn]
        .iter()
        .filter_map(|m| encode_update(m, entities))
        .flatten()
        .collect();
    for viewer in viewers {
        if viewer == id {
            continue;
        }
        if let Some(p) = entities.player(viewer) {
            for packet in &packets {
                p.connection.sink.send_shared(packet);
            }
        }
    }
}
