package com.sharedfate.sync;

import com.mojang.authlib.GameProfile;
import com.sharedfate.TestBootstrap;
import com.sharedfate.team.ShareTeam;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class VictoryInventoryTest {
	@Test
	void 승리_기록을_저장해도_팀원에게_책을_주지_않는다(@TempDir Path dir) throws Exception {
		TestBootstrap.ensureInitialized();
		// 실제 인벤토리를 쓰되 서버와 접속 명단은 승리 처리에 필요한 필드만 채운다.
		Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
		field.setAccessible(true);
		var unsafe = (sun.misc.Unsafe) field.get(null);
		var server = (DedicatedServer) unsafe.allocateInstance(DedicatedServer.class);
		var players = (DedicatedPlayerList) unsafe.allocateInstance(DedicatedPlayerList.class);
		var player = (ServerPlayer) unsafe.allocateInstance(ServerPlayer.class);
		UUID id = UUID.randomUUID();
		ShareTeam team = new ShareTeam(UUID.randomUUID(), "원정대", List.of(id));
		set(MinecraftServer.class, server, "playerList", players);
		set(PlayerList.class, players, "playersByUUID", Map.of(id, player));
		set(Entity.class, player, "uuid", id);
		set(Player.class, player, "gameProfile", new GameProfile(id, "Steve"));
		set(Player.class, player, "inventory", new Inventory(player, new EntityEquipment()));

		Path ledger = dir.resolve(DamageLedger.FILE_NAME);
		try {
			DamageLedger.loadForTesting(ledger);
			DamageLedger.record(team.teamId(), team.name(), id, "Steve", 1, 4.5);
			DamageLedger.noteRunEnd(team, 1, null, List.of());
			DamageLedger.saveVictoryMembers(server, team);
			assertTrue(player.getInventory().isEmpty());
			DamageLedger.loadForTesting(ledger);
			assertEquals(4.5, DamageLedger.summaryFor(team).topDamage());
		} finally {
			DamageLedger.clearState();
		}
	}

	private static void set(Class<?> owner, Object target, String name, Object value) throws Exception {
		Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}
}
