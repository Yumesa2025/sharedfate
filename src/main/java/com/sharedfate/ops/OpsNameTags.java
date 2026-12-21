package com.sharedfate.ops;

import com.sharedfate.SharedFateMod;
import com.sharedfate.net.TeamBroadcaster;
import com.sharedfate.mixin.OpsDisplayInvoker;
import com.sharedfate.mixin.OpsTextDisplayInvoker;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.*;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.*;

import java.nio.file.*;
import java.util.*;

/** 팀과 표시 엔티티는 패킷으로만 보낸다. 실제 점수판과 월드 저장에는 넣지 않는다. */
public final class OpsNameTags {
	private static volatile Map<UUID, Component> names = Map.of();
	private final OpsProfiles profiles;
	private final Map<UUID, Tag> tags = new HashMap<>();
	private int ticks;

	private OpsNameTags(Path path) {
		profiles = new OpsProfiles(path);
	}

	public static Component display(ServerPlayer player) {
		return names.isEmpty() ? null : names.get(player.getUUID());
	}

	public static String plain(ServerPlayer player) {
		Component name = display(player);
		return name == null ? player.getPlainTextName() : name.getString();
	}

	static void register(Path root, String file) {
		if (file == null || file.isBlank()) return;
		OpsNameTags manager;
		try {
			manager = new OpsNameTags(root.resolve(file));
		} catch (InvalidPathException e) {
			SharedFateMod.LOGGER.warn("[OPS] 잘못된 profilesFile 경로: {}", file);
			return;
		}
		ServerPlayerEvents.JOIN.register(player -> {
			if (!OpsMode.isObserver(player.getUUID())) manager.refresh(player.level().getServer(), true);
		});
		ServerPlayerEvents.LEAVE.register(player -> {
			for (Tag tag : manager.tags.values()) tag.forget(player.getUUID());
			manager.remove(player.getUUID(), player.level().getServer());
		});
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (++manager.ticks % 60 == 0) manager.refresh(server, false);
			var list = server.getPlayerList();
			if (manager.tags.isEmpty()) return;
			var viewers = OpsMode.participants(list.getPlayers());
			for (var entry : manager.tags.entrySet()) {
				ServerPlayer owner = list.getPlayer(entry.getKey());
				if (owner != null) entry.getValue().tick(owner, viewers);
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			manager.tags.clear();
			names = Map.of();
		});
	}

	private void remove(UUID id, MinecraftServer server) {
		Tag old = tags.remove(id);
		if (old == null) return;
		old.clear(server);
		var remaining = new HashMap<>(names);
		remaining.remove(id);
		names = Map.copyOf(remaining);
	}

	private void refresh(MinecraftServer server, boolean join) {
		profiles.reload(join);
		var list = server.getPlayerList();
		Map<UUID, Component> next = new HashMap<>();
		List<ServerPlayer> changed = new ArrayList<>();
		var participants = OpsMode.participants(list.getPlayers());
		for (var player : participants) {
			UUID id = player.getUUID();
			var name = profiles.display(id, player.getPlainTextName());
			if (name != null) next.put(id, name);
			if (Objects.equals(names.get(id), name)) continue;
			changed.add(player);
			Tag old = tags.remove(id);
			if (old != null) old.clear(server);
			if (name != null) tags.put(id, new Tag(player, name));
		}
		names = Map.copyOf(next);
		if (changed.isEmpty()) return;
		participants.forEach(TeamBroadcaster::sendTo);
		// 일반 탭 목록 갱신은 관전자도 받을 수 있는 바닐라 패킷이다.
		list.broadcastAll(new ClientboundPlayerInfoUpdatePacket(
				EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME), changed));
	}

	private record View(ServerPlayer player, ServerLevel level) {}

	private static final class Tag {
		private final PlayerTeam team;
		private final Display.TextDisplay display;
		private final Set<UUID> hidden = new HashSet<>();
		private final Map<UUID, View> shown = new HashMap<>();

		Tag(ServerPlayer owner, Component name) {
			team = new PlayerTeam(new Scoreboard(), "sfnt_" + owner.getUUID().toString().replace("-", "").substring(0, 11));
			team.setNameTagVisibility(Team.Visibility.NEVER);
			team.getPlayers().add(owner.getScoreboardName());
			display = new Display.TextDisplay(EntityTypes.TEXT_DISPLAY, owner.level());
			var text = (OpsTextDisplayInvoker) (Object) display;
			text.invokeSetText(name);
			text.invokeSetBackgroundColor(0x40000000);
			var settings = (OpsDisplayInvoker) (Object) display;
			settings.invokeSetBillboardConstraints(Display.BillboardConstraints.CENTER);
			settings.invokeSetPosRotInterpolationDuration(1);
		}

		void forget(UUID viewer) {
			hidden.remove(viewer);
			shown.remove(viewer);
		}

		void clear(MinecraftServer server) {
			for (var viewer : OpsMode.participants(server.getPlayerList().getPlayers())) {
				if (shown.containsKey(viewer.getUUID())) hide(viewer);
				if (hidden.contains(viewer.getUUID()))
					viewer.connection.send(ClientboundSetPlayerTeamPacket.createRemovePacket(team));
			}
		}

		private void hide(ServerPlayer viewer) {
			shown.remove(viewer.getUUID());
			viewer.connection.send(new ClientboundRemoveEntitiesPacket(display.getId()));
		}

		void tick(ServerPlayer owner, List<ServerPlayer> viewers) {
			boolean visible = owner.isAlive() && !owner.isSpectator() && !owner.isInvisible()
					&& !owner.isCrouching() && !owner.isShiftKeyDown();
			Vec3 pos = owner.position().add(0, owner.getBbHeight() + 0.5, 0);
			var move = new PositionMoveRotation(pos, Vec3.ZERO, 0, 0);
			for (var viewer : viewers) {
				if (viewer == owner) continue;
				UUID id = viewer.getUUID();
				if (hidden.add(id)) viewer.connection.send(ClientboundSetPlayerTeamPacket.createAddOrModifyPacket(team, true));
				boolean show = visible && owner.level() == viewer.level() && owner.distanceToSqr(viewer) <= 24 * 24;
				View previous = shown.get(id);
				// 차원 이동이나 리스폰으로 클라이언트 월드가 바뀌면 다시 생성한다.
				if (previous != null && (!show || previous.player != viewer || previous.level != viewer.level())) hide(viewer);
				if (!show) continue;
				if (!shown.containsKey(id)) {
					viewer.connection.send(new ClientboundAddEntityPacket(display.getId(), display.getUUID(),
							pos.x, pos.y, pos.z, 0, 0, EntityTypes.TEXT_DISPLAY, 0, Vec3.ZERO, 0));
					viewer.connection.send(new ClientboundSetEntityDataPacket(display.getId(), display.getEntityData().getNonDefaultValues()));
					shown.put(id, new View(viewer, viewer.level()));
				} else {
					viewer.connection.send(ClientboundTeleportEntityPacket.teleport(display.getId(), move, Set.of(), false));
				}
			}
		}
	}
}
