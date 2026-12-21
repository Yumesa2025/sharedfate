package com.sharedfate.enchant;

import com.sharedfate.SharedFateMod;
import com.sharedfate.TestBootstrap;
import com.sharedfate.config.SharedFateConfig;
import com.sharedfate.inventory.*;
import com.sharedfate.net.ClientModGate;
import com.sharedfate.storage.TeamStorage;
import com.sharedfate.team.TeamState;
import net.minecraft.world.entity.player.Player;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.Level;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.equine.*;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.*;
import org.junit.jupiter.api.*;

import java.util.*;
import java.util.function.Function;

import static com.sharedfate.enchant.EnchantmentDiamondCostTest.*;
import static net.minecraft.world.item.Items.*;
import static net.minecraft.world.item.crafting.RecipePropertySet.*;
import static org.junit.jupiter.api.Assertions.*;

class QuickMoveParityTest {
	private static SharedFateConfig previous;

	@BeforeAll
	static void init() throws Exception {
		TestBootstrap.ensureInitialized();
		previous = SharedFateMod.config;
		SharedFateMod.config = new SharedFateConfig();
		SharedFateMod.config.mainInventoryRows = 6;
		bind(IRON_SWORD.builtInRegistryHolder(), Set.of());
		bind(DYE.red().builtInRegistryHolder(), Set.of(ItemTags.LOOM_DYES));
		bind(DIRT.builtInRegistryHolder(), Set.of());
		bind(EMERALD.builtInRegistryHolder(), Set.of(ItemTags.BEACON_PAYMENT_ITEMS));
		bind(EntityTypes.LLAMA.builtInRegistryHolder(), Set.of());
		bind(EntityTypes.HORSE.builtInRegistryHolder(), Set.of(EntityTypeTags.CAN_EQUIP_SADDLE));
	}

	// 시험에는 데이터팩 태그가 없어 필요한 것만 묶고 시험 뒤 원래 상태로 되돌린다.
	private static final Map<Object, Object> tags = new IdentityHashMap<>();

	private static void bind(Object holder, Set<?> values) throws Exception {
		var field = holder.getClass().getDeclaredField("tags");
		field.setAccessible(true);
		tags.put(holder, field.get(holder));
		var bind = holder.getClass().getDeclaredMethod("bindTags", Collection.class);
		bind.setAccessible(true);
		bind.invoke(holder, values);
	}

	@AfterAll
	static void restore() throws Exception {
		for (var entry : tags.entrySet()) {
			setField(entry.getKey().getClass(), entry.getKey(), "tags", entry.getValue());
		}
		ExpandedInventoryManager.clearRuntimeState();
		SharedFateMod.config = previous;
	}

	private record Screen(String name, Function<Inventory, AbstractContainerMenu> open, Item... items) {}

	@TestFactory
	List<DynamicTest> 위_세_줄과_추가_칸의_목적지가_같다() {
		var screens = new ArrayList<>(List.of(
				new Screen("인챈트", i -> new EnchantmentMenu(1, i), IRON_SWORD, LAPIS_LAZULI, DIAMOND),
				new Screen("모루", i -> new AnvilMenu(1, i), IRON_SWORD, DIAMOND),
				new Screen("대장장이", i -> new SmithingMenu(1, i), NETHERITE_UPGRADE_SMITHING_TEMPLATE),
				new Screen("연마석", i -> new GrindstoneMenu(1, i), IRON_SWORD),
				new Screen("직조기", i -> new LoomMenu(1, i), BANNER.white(), DYE.red()),
				new Screen("지도", i -> new CartographyTableMenu(1, i), PAPER),
				new Screen("석재", i -> new StonecutterMenu(1, i), STONE),
				new Screen("작업대", i -> new CraftingMenu(1, i), OAK_PLANKS),
				new Screen("화로", i -> new FurnaceMenu(1, i), RAW_IRON, COAL),
				new Screen("훈연기", i -> new SmokerMenu(1, i), BEEF, COAL),
				new Screen("용광로", i -> new BlastFurnaceMenu(1, i), RAW_IRON, COAL),
				new Screen("통", i -> ChestMenu.threeRows(1, i), IRON_SWORD),
				new Screen("셜커", i -> new ShulkerBoxMenu(1, i), STONE, SHULKER_BOX),
				new Screen("호퍼", i -> new HopperMenu(1, i), STONE),
				new Screen("발사기·공급기", i -> new DispenserMenu(1, i), ARROW),
				new Screen("양조대", i -> new BrewingStandMenu(1, i), BLAZE_POWDER, NETHER_WART),
				new Screen("신호기", i -> new BeaconMenu(1, i), EMERALD),
				new Screen("주민", i -> new MerchantMenu(1, i), EMERALD),
				new Screen("말", i -> mount(i, false), SADDLE),
				new Screen("라마", i -> mount(i, true), CARPET.white()),
				new Screen("제작기", i -> new CrafterMenu(1, i), STONE),
				new Screen("인벤토리", i -> new InventoryMenu(i, true, i.player), IRON_HELMET)));
		var types = List.of(MenuType.GENERIC_9x1, MenuType.GENERIC_9x2, MenuType.GENERIC_9x3,
				MenuType.GENERIC_9x4, MenuType.GENERIC_9x5, MenuType.GENERIC_9x6);
		for (var type : types) {
			int rows = types.indexOf(type) + 1;
			screens.add(new Screen("상자 " + rows, i -> new ChestMenu(type, 1, i,
					new SimpleContainer(rows * 9), rows), IRON_SWORD));
		}
		var tests = new ArrayList<DynamicTest>();
		for (var screen : screens) {
			var items = new ArrayList<>(List.of(screen.items));
			items.add(DIRT);
			for (int count : List.of(18, 27)) {
				for (Item item : items) {
					tests.add(DynamicTest.dynamicTest(screen.name + " " + count + " " + item,
							() -> assertEquals(destination(screen, count, item, false),
									destination(screen, count, item, true))));
				}
			}
		}
		return tests;
	}

	private static HorseInventoryMenu mount(Inventory inventory, boolean llama) {
		try {
			var animal = (AbstractHorse) unsafe().allocateInstance(llama ? Llama.class : Horse.class);
			setField(Entity.class, animal, "level", inventory.player.level());
			setField(Entity.class, animal, "firstTick", true);
			setField(Entity.class, animal, "type", llama ? EntityTypes.LLAMA : EntityTypes.HORSE);
			setField(Mob.class, animal, "dropChances", DropChances.DEFAULT);
			setField(LivingEntity.class, animal, "equipment", new EntityEquipment());
			return new HorseInventoryMenu(1, inventory, new SimpleContainer(llama ? 3 : 0), animal, llama ? 1 : 0);
		} catch (Exception e) {
			throw new AssertionError(e);
		}
	}

	private static RecipePropertySet accepts(Item item) {
		return RecipePropertySet.create(List.of(Ingredient.of(item)));
	}

	private static Player preparePlayer(int count) throws Exception {
		ExpandedInventoryManager.clearRuntimeState();
		var player = hollowPlayer(false);
		var level = (MenuLevel) unsafe().allocateInstance(MenuLevel.class);
		level.recipes = (RecipeManager) unsafe().allocateInstance(RecipeManager.class);
		setField(RecipeManager.class, level.recipes, "propertySets", Map.of(
				FURNACE_INPUT, accepts(RAW_IRON), BLAST_FURNACE_INPUT, accepts(RAW_IRON),
				SMOKER_INPUT, accepts(BEEF), BREWING_REAGENTS, accepts(NETHER_WART),
				SMITHING_TEMPLATE, accepts(NETHERITE_UPGRADE_SMITHING_TEMPLATE)));
		setField(RecipeManager.class, level.recipes, "stonecutterRecipes",
				new SelectableRecipe.SingleInputSet<StonecutterRecipe>(List.of(
						new SelectableRecipe.SingleInputEntry<>(Ingredient.of(STONE),
								new SelectableRecipe<>(Ingredient.of(STONE).display(), Optional.empty())))));
		setField(RecipeManager.class, level.recipes, "recipes", RecipeMap.EMPTY);
		setField(Level.class, level, "registryAccess", new RegistryAccess.ImmutableRegistryAccess(List.of(
				new MappedRegistry<>(Registries.BANNER_PATTERN, com.mojang.serialization.Lifecycle.stable()))));
		setField(Entity.class, player, "firstTick", true);
		setField(Entity.class, player, "type", EntityTypes.PLAYER);
		setField(Entity.class, player, "level", level);
		ExpandedInventoryManager.extraFor(player).setClientActive(true);
		ExpandedInventoryManager.setClientUnlockedSlots(count);
		return player;
	}

	private static int destination(Screen screen, int count, Item item, boolean extra) throws Exception {
		var player = preparePlayer(count);
		var menu = screen.open.apply(player.getInventory());
		var layout = (ExpandedMenuLayout) menu;
		int first = layout.sharedfate$extraSlotStart();
		assertTrue(first > 0);
		assertEquals(count == 27, menu.getSlot(first + 26).isActive());
		// 모든 물건을 받는 창은 흙을 시험할 때 목적지를 가득 채워 거절을 재현한다.
		if (item == DIRT) {
			int start = menu instanceof CraftingMenu ? 1 : menu instanceof HorseInventoryMenu ? 2 : 0;
			int end = menu instanceof EnchantmentMenu ? 1 : menu instanceof AnvilMenu ? 2
					: menu instanceof ChestMenu || menu instanceof HopperMenu || menu instanceof DispenserMenu
					|| menu instanceof CraftingMenu || menu instanceof CrafterMenu || menu instanceof HorseInventoryMenu
					|| menu instanceof ShulkerBoxMenu ? layout.sharedfate$playerSlotStart() : 0;
			for (int slot = start; slot < end; slot++) {
				menu.getSlot(slot).set(new ItemStack(IRON_SWORD));
			}
		}
		int source = extra ? first + count - 1 : layout.sharedfate$playerSlotStart();
		menu.getSlot(source).set(new ItemStack(item));
		menu.clicked(source, 0, ContainerInput.QUICK_MOVE, player);

		assertEquals(1, total(menu, item));
		var target = menu.slots.stream().filter(s -> s.getItem().is(item)).findFirst().orElseThrow();
		assertTrue(target.isActive());
		// 거절 뒤 핫바로 보내는 갈래가 없는 메뉴는 출발 칸 그대로다.
		if (item == SHULKER_BOX || item == DIRT && (menu instanceof EnchantmentMenu
				|| menu instanceof AnvilMenu || menu instanceof GrindstoneMenu || menu instanceof ChestMenu
				|| menu instanceof ShulkerBoxMenu || menu instanceof HopperMenu
				|| menu instanceof DispenserMenu || menu instanceof CrafterMenu)) {
			assertEquals(source, target.index);
			return -1; // 출발 번호가 달라도 같은 제자리 결과다.
		}
		assertFalse(menu.getSlot(source).hasItem());
		int hotbar = layout.sharedfate$playerSlotStart() + 27;
		if (item == DIRT || menu instanceof MerchantMenu) {
			assertEquals(hotbar, target.index);
		} else if (item == DIAMOND) {
			assertEquals(first + 27, target.index);
		} else if (menu instanceof InventoryMenu) {
			assertEquals(5, target.index);
		} else {
			int expected = item == LAPIS_LAZULI || item == COAL || item == PAPER || item == DYE.red()
					|| item == CARPET.white() || menu instanceof CraftingMenu ? 1
					: item == BLAZE_POWDER ? 4 : item == NETHER_WART ? 3 : 0;
			assertEquals(expected, target.index);
		}
		return target.index;
	}

	private enum Case { 가득_찬_상자, 열_개만_받는_상자, 찬_인챈트대, 팀_창고, 쉬프트_더블클릭 }

	@TestFactory
	List<DynamicTest> 거절과_부분_이동은_바닐라와_같다() {
		var tests = new ArrayList<DynamicTest>();
		for (var scenario : Case.values()) {
			for (int count : List.of(18, 27)) {
				tests.add(DynamicTest.dynamicTest(scenario + " " + count, () -> {
					var vanilla = remaining(scenario, count, true, false);
					assertEquals(vanilla, remaining(scenario, count, false, false));
					assertEquals(vanilla, remaining(scenario, count, false, true));
				}));
			}
		}
		return tests;
	}

	private static List<Integer> remaining(Case scenario, int count, boolean vanilla, boolean extra)
			throws Exception {
		var player = preparePlayer(count);
		if (vanilla) {
			// 모드 악수가 없는 일반 서버 접속과 같은 바닐라 메뉴를 연다.
			setField(Level.class, player.level(), "isClientSide", true);
			assertFalse(ClientModGate.enabledFor(player));
		}
		var inventory = player.getInventory();
		boolean enchant = scenario == Case.찬_인챈트대;
		boolean partial = scenario == Case.열_개만_받는_상자;
		Item item = enchant ? IRON_SWORD : DIRT;
		AbstractContainerMenu menu;
		int main;
		if (enchant) {
			menu = new EnchantmentMenu(1, inventory);
			menu.getSlot(0).set(new ItemStack(IRON_SWORD));
			main = 2;
		} else if (scenario == Case.팀_창고) {
			var constructor = TeamStorage.Container.class.getDeclaredConstructor(TeamState.class);
			constructor.setAccessible(true);
			menu = ChestMenu.sixRows(1, inventory, constructor.newInstance(TeamState.fresh(20)));
			assertFalse(menu.getSlot(0).mayPlace(new ItemStack(item)));
			main = TeamStorage.VISIBLE;
		} else {
			menu = ChestMenu.threeRows(1, inventory);
			main = 27;
			for (int i = 0; i < main; i++) menu.getSlot(i).set(new ItemStack(STONE, 64));
			if (partial) menu.getSlot(0).set(new ItemStack(item, 54));
		}
		int first = ((ExpandedMenuLayout) menu).sharedfate$extraSlotStart();
		if (vanilla) assertEquals(main + 36, menu.slots.size());
		else assertTrue(first > 0);
		int source = extra ? first + count - 1 : main;
		// 쉬프트 더블클릭은 같은 물건을 가진 각 칸에 QUICK_MOVE를 보낸다.
		int step = extra ? -1 : 1;
		var sources = scenario == Case.쉬프트_더블클릭 ? List.of(source, source + step, source + 2 * step)
				: List.of(source);
		for (int index : sources) menu.getSlot(index).set(new ItemStack(item, enchant ? 1 : 64));
		int before = total(menu, item);
		for (int index : sources) menu.clicked(index, 0, ContainerInput.QUICK_MOVE, player);
		assertEquals(before, total(menu, item));
		for (int i = main + 27; i < main + 36; i++) assertFalse(menu.getSlot(i).hasItem());
		if (partial) assertEquals(64, menu.getSlot(0).getItem().getCount());
		for (int index : sources) {
			assertTrue(menu.getSlot(index).getItem().is(item));
			assertEquals(enchant ? 1 : partial ? 54 : 64, menu.getSlot(index).getItem().getCount());
		}
		return sources.stream().map(i -> menu.getSlot(i).getItem().getCount()).toList();
	}

	private static int total(AbstractContainerMenu menu, Item item) {
		return menu.slots.stream().map(Slot::getItem).filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
	}
}
