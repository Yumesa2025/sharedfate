package com.sharedfate.inventory;

import com.sharedfate.SharedFateMod;
import com.sharedfate.TestBootstrap;
import com.sharedfate.config.SharedFateConfig;
import com.sharedfate.net.*;
import com.sharedfate.ops.OpsMode;
import com.sharedfate.team.*;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static com.sharedfate.inventory.InventoryTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

class ContainerInitialContentTest {
	private final SharedFateConfig previous = SharedFateMod.config;
	private final boolean previousOps = OpsMode.enabled;
	private ServerPlayer sender;

	private static class ClientPlayer extends Player {
		ClientPlayer() { super(null, null); }
		@Override public GameType gameMode() { return GameType.SURVIVAL; }
	}

	// 화로 생성자는 양쪽 모두 월드에서 조합법을 조회한다.
	private static class MenuLevel extends ServerLevel {
		RecipeManager recipes;
		MenuLevel() { super(null, null, null, null, null, null, null, false); }
		@Override public RecipeManager recipeAccess() { return recipes; }
	}

	private static MenuLevel level(boolean client) throws Exception {
		var level = shell(MenuLevel.class);
		set(Level.class, level, "isClientSide", client);
		level.recipes = shell(RecipeManager.class);
		set(RecipeManager.class, level.recipes, "propertySets", Map.of());
		return level;
	}

	@BeforeEach
	void setup(@TempDir Path dir) throws Exception {
		TestBootstrap.ensureInitialized();
		ClientModGate.resetClient();
		SharedFateMod.config = new SharedFateConfig();
		SharedFateMod.config.mainInventoryRows = 6;
		OpsMode.enabled = true;
		var server = server(dir);
		TeamLookup.setServer(server);
		var level = level(false);
		set(ServerLevel.class, level, "server", server);
		sender = shell(ServerPlayer.class);
		prepare(sender, level);
		assertNotNull(TeamManager.get(server).createTeam("fate1", sender.getUUID(), TeamState.fresh(20F)));
		assertEquals(18, ExpandedInventoryManager.unlockedFor(sender));
	}

	@AfterEach
	void cleanup() {
		ClientModGate.resetClient();
		ExpandedInventoryManager.clearRuntimeState();
		TeamLookup.setServer(null);
		SharedFateMod.config = previous;
		OpsMode.enabled = previousOps;
	}

	@Test
	void 운영_상자_첫_내용() throws Exception {
		check(ChestMenu.threeRows(1, sender.getInventory(), new SimpleContainer(27)), 27);
	}

	@Test
	void 운영_큰상자_첫_내용() throws Exception {
		check(ChestMenu.sixRows(2, sender.getInventory(), new SimpleContainer(54)), 54);
	}

	@Test
	void 운영_화로_첫_내용() throws Exception {
		check(new FurnaceMenu(3, sender.getInventory(), new SimpleContainer(3), new SimpleContainerData(4)), 3);
	}

	// 서버 메뉴가 동기화기를 붙이는 즉시 보낸 첫 내용만 받는다.
	private static class Capture implements ContainerSynchronizer {
		ClientboundContainerSetContentPacket packet;

		@Override public RemoteSlot createSlot() { return RemoteSlot.PLACEHOLDER; }
		@Override public void sendSlotChange(AbstractContainerMenu menu, int i, ItemStack stack) { fail(); }
		@Override public void sendCarriedChange(AbstractContainerMenu menu, ItemStack stack) { fail(); }
		@Override public void sendDataChange(AbstractContainerMenu menu, int i, int value) { fail(); }

		@Override
		public void sendInitialData(AbstractContainerMenu menu, List<ItemStack> items, ItemStack carried, int[] data) {
			assertNull(packet);
			packet = new ClientboundContainerSetContentPacket(menu.containerId, menu.incrementStateId(), items, carried);
		}
	}

	private void check(AbstractContainerMenu server, int size) throws Exception {
		assertEquals(size + 36 + 27, server.slots.size());
		for (int i = 0; i < server.slots.size(); i++) {
			server.getSlot(i).set(new ItemStack(i < 64 ? Items.STONE : Items.DIRT, i % 64 + 1));
		}
		var capture = new Capture();
		server.setSynchronizer(capture);
		var packet = capture.packet;
		assertNotNull(packet);
		assertEquals(server.slots.size(), packet.items().size());

		ClientModGate.accept(HandshakePayload.current());
		ClientModGate.accept(TeamLockPayload.current());
		ClientModGate.accept(new AbandonPayload(true));
		assertTrue(ClientModGate.participant());
		// 팀 표시가 늦거나 해금 수가 서버와 달라도 첫 패킷만으로 모든 칸이 채워져야 한다.
		for (int unlocked : new int[]{0, 18, 27}) {
			var player = shell(ClientPlayer.class);
			prepare(player, level(true));
			player.setUUID(sender.getUUID());
			ExpandedInventoryManager.setClientUnlockedSlots(unlocked);
			var client = server.getType().create(packet.containerId(), player.getInventory());
			player.containerMenu = client;
			ExpandedInventoryManager.setClientTeamActive(player, unlocked > 0);
			assertEquals(server.slots.size(), client.slots.size());
			assertEquals(size + 36, ((ExpandedMenuLayout) client).sharedfate$extraSlotStart());
			assertEquals(unlocked > 0, client.getSlot(size + 36).isActive());
			assertFalse(client.getSlot(0).hasItem());
			client.initializeContents(packet.stateId(), packet.items(), packet.carriedItem());
			for (int i = 0; i < server.slots.size(); i++) {
				assertEquals(server.getSlot(i).getContainerSlot(), client.getSlot(i).getContainerSlot());
				assertTrue(ItemStack.matches(server.getSlot(i).getItem(), client.getSlot(i).getItem()), "칸 " + i);
			}
		}
	}
}
