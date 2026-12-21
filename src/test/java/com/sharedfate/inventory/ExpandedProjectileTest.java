package com.sharedfate.inventory;

import com.sharedfate.SharedFateMod;
import com.sharedfate.TestBootstrap;
import com.sharedfate.config.SharedFateConfig;
import com.sharedfate.net.ClientModGate;
import com.sharedfate.net.HandshakePayload;
import com.sharedfate.team.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerListener;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.*;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ExpandedProjectileTest {
	private final Map<Object, Object> tags = new IdentityHashMap<>();
	private final SharedFateConfig previous = SharedFateMod.config;
	private ServerPlayer player;
	private TeamState state;

	private static class ClientPlayer extends Player {
		ClientPlayer() { super(null, null); }
		@Override public GameType gameMode() { return GameType.SURVIVAL; }
		boolean started;
		@Override public void startUsingItem(InteractionHand hand) { started = true; }
	}

	private static <T> T shell(Class<T> type) throws Exception {
		var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
		field.setAccessible(true);
		return type.cast(((sun.misc.Unsafe) field.get(null)).allocateInstance(type));
	}

	private static void set(Class<?> owner, Object target, String name, Object value) throws Exception {
		var field = owner.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	private static void prepare(Player p, Level level) throws Exception {
		set(Entity.class, p, "level", level);
		set(Entity.class, p, "position", net.minecraft.world.phys.Vec3.ZERO);
		set(Entity.class, p, "random", net.minecraft.util.RandomSource.create());
		set(Level.class, level, "random", net.minecraft.util.RandomSource.create());
		set(Entity.class, p, "uuid", UUID.randomUUID());
		set(Player.class, p, "abilities", new Abilities());
		var equipment = new TeamAwareEquipment(p);
		set(LivingEntity.class, p, "equipment", equipment);
		set(Player.class, p, "inventory", new Inventory(p, equipment));
	}

	@BeforeEach
	void setup(@TempDir Path dir) throws Exception {
		TestBootstrap.ensureInitialized();
		SharedFateMod.config = new SharedFateConfig();
		SharedFateMod.config.mainInventoryRows = 6;
		// 시험 환경에서는 데이터팩의 화살 태그가 비어 있다.
		var arrows = List.of(Items.ARROW, Items.SPECTRAL_ARROW, Items.TIPPED_ARROW);
		for (Item item : List.of(Items.ARROW, Items.SPECTRAL_ARROW, Items.TIPPED_ARROW,
				Items.AIR, Items.BOW, Items.CROSSBOW, Items.FIREWORK_ROCKET)) {
			var holder = item.builtInRegistryHolder();
			var field = holder.getClass().getDeclaredField("tags");
			field.setAccessible(true);
			tags.put(holder, field.get(holder));
			var bind = holder.getClass().getDeclaredMethod("bindTags", Collection.class);
			bind.setAccessible(true);
			bind.invoke(holder, arrows.contains(item) ? List.of(ItemTags.ARROWS) : List.of());
		}
		var server = shell(DedicatedServer.class);
		set(MinecraftServer.class, server, "savedDataStorage",
				new SavedDataStorage(dir, null, TestBootstrap.registries()));
		var managers = shell(net.minecraft.server.ReloadableServerResources.class);
		set(managers.getClass(), managers, "fullRegistryHolder",
				new net.minecraft.server.ReloadableServerRegistries.Holder(TestBootstrap.registries()));
		var resources = MinecraftServer.class.getDeclaredField("resources").getType().getDeclaredConstructors()[0];
		resources.setAccessible(true);
		set(MinecraftServer.class, server, "resources", resources.newInstance(null, managers));
		var level = shell(ServerLevel.class);
		set(ServerLevel.class, level, "server", server);
		TeamLookup.setServer(server);
		player = shell(ServerPlayer.class);
		prepare(player, level);
		state = TeamState.fresh(20F);
		assertNotNull(TeamManager.get(server).createTeam("fate1", player.getUUID(), state));
		assertEquals(18, ExpandedInventoryManager.unlockedFor(player));
	}

	@AfterEach
	void cleanup() throws Exception {
		for (var entry : tags.entrySet()) {
			set(entry.getKey().getClass(), entry.getKey(), "tags", entry.getValue());
		}
		ClientModGate.resetClient();
		ExpandedInventoryManager.clearRuntimeState();
		TeamLookup.setServer(null);
		SharedFateMod.config = previous;
	}

	private boolean loadCrossbow(ItemStack weapon) throws Exception {
		var load = CrossbowItem.class.getDeclaredMethod("tryLoadProjectiles", LivingEntity.class, ItemStack.class);
		load.setAccessible(true);
		return (boolean) load.invoke(null, player, weapon);
	}

	private void fire(ItemStack weapon, Item item, int remaining) throws Exception {
		var ammo = new ItemStack(item, 2);
		state.extraItems.set(17, ammo);
		assertSame(ammo, player.getProjectile(weapon));
		if (weapon.is(Items.CROSSBOW)) {
			assertTrue(loadCrossbow(weapon));
		} else {
			var draw = ProjectileWeaponItem.class.getDeclaredMethod("draw", ItemStack.class, ItemStack.class, LivingEntity.class);
			draw.setAccessible(true);
			assertEquals(1, ((List<?>) draw.invoke(null, weapon, ammo, player)).size());
		}
		assertEquals(remaining, state.extraItems.get(17).getCount());
	}

	@Test void 장전_뒤_마지막_한_발까지_메뉴가_동기화한다() throws Exception {
		var menu = new InventoryMenu(player.getInventory(), true, player);
		assertFalse(menu.getSlot(46 + 18).mayPlace(new ItemStack(Items.ARROW)));
		var counts = new ArrayList<Integer>();
		menu.addSlotListener(new ContainerListener() {
			@Override public void slotChanged(AbstractContainerMenu source, int slot, ItemStack stack) {
				if (slot == 46 + 17) counts.add(stack.getCount());
			}
			@Override public void dataChanged(AbstractContainerMenu source, int key, int value) {}
		});
		state.extraItems.set(17, new ItemStack(Items.SPECTRAL_ARROW, 2));
		menu.broadcastChanges();
		for (int i = 0; i < 2; i++) {
			assertTrue(loadCrossbow(new ItemStack(Items.CROSSBOW)));
			menu.broadcastChanges();
		}
		assertEquals(List.of(2, 1, 0), counts);
		assertTrue(player.getProjectile(new ItemStack(Items.CROSSBOW)).isEmpty());
	}

	@Test void 화살_세_종류를_한_발씩_쓴다() throws Exception {
		for (Item weapon : List.of(Items.BOW, Items.CROSSBOW)) {
			for (Item ammo : List.of(Items.ARROW, Items.SPECTRAL_ARROW, Items.TIPPED_ARROW)) {
				fire(new ItemStack(weapon), ammo, 1);
			}
		}
	}

	@Test void 석궁은_기본_칸과_추가_칸의_폭죽을_장전하지_않는다() throws Exception {
		var rockets = new ItemStack(Items.FIREWORK_ROCKET, 2);
		player.getInventory().setItem(35, rockets);
		assertFalse(loadCrossbow(new ItemStack(Items.CROSSBOW)));
		player.getInventory().setItem(35, ItemStack.EMPTY);
		state.extraItems.set(17, rockets);
		assertFalse(loadCrossbow(new ItemStack(Items.CROSSBOW)));
		assertEquals(2, rockets.getCount());
	}

	@Test void 석궁은_주손과_보조손의_폭죽을_장전한다() throws Exception {
		for (int slot : List.of(0, 40)) {
			var rockets = new ItemStack(Items.FIREWORK_ROCKET, 2);
			player.getInventory().setItem(slot, rockets);
			assertTrue(loadCrossbow(new ItemStack(Items.CROSSBOW)));
			assertEquals(1, rockets.getCount());
			player.getInventory().setItem(slot, ItemStack.EMPTY);
		}
	}

	@Test void 창작은_추가_칸의_분광_화살을_보존한다() throws Exception {
		player.getAbilities().instabuild = true;
		fire(new ItemStack(Items.BOW), Items.SPECTRAL_ARROW, 2);
	}

	@Test void 무한은_일반_화살을_보존한다() throws Exception {
		var bow = new ItemStack(Items.BOW);
		bow.enchant(TestBootstrap.registries().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.INFINITY), 1);
		fire(bow, Items.ARROW, 2);
	}

	@Test void 손과_기본_칸이_먼저다() {
		var bow = new ItemStack(Items.BOW);
		state.extraItems.set(0, new ItemStack(Items.ARROW));
		var normal = new ItemStack(Items.TIPPED_ARROW);
		player.getInventory().setItem(35, normal);
		assertSame(normal, player.getProjectile(bow));
		var held = new ItemStack(Items.SPECTRAL_ARROW);
		player.getInventory().setItem(40, held);
		assertSame(held, player.getProjectile(bow));
	}

	@Test void 클라이언트는_부활_뒤에도_열린_칸으로만_활을_당긴다() throws Exception {
		var old = shell(ClientPlayer.class);
		var p = shell(ClientPlayer.class);
		var level = shell(ServerLevel.class);
		set(Level.class, level, "isClientSide", true);
		prepare(old, level);
		prepare(p, level);
		set(Entity.class, p, "uuid", old.getUUID());
		ClientModGate.accept(HandshakePayload.current());
		ExpandedInventoryManager.setClientUnlockedSlots(18);
		ExpandedInventoryManager.setClientTeamActive(old, true);
		var bow = new ItemStack(Items.BOW);
		var arrow = new ItemStack(Items.ARROW);
		ExpandedInventoryManager.extraFor(old).setItem(0, arrow);
		assertSame(arrow, old.getProjectile(bow));
		var extra = ExpandedInventoryManager.extraFor(p);
		p.getInventory().setItem(0, bow);
		extra.setItem(18, new ItemStack(Items.ARROW));
		assertTrue(p.getProjectile(bow).isEmpty());
		extra.setItem(17, new ItemStack(Items.TIPPED_ARROW));
		Items.BOW.use(level, p, InteractionHand.MAIN_HAND);
		assertTrue(p.started);
		ExpandedInventoryManager.setClientTeamActive(p, false);
		assertTrue(p.getProjectile(bow).isEmpty());
	}
}
