package com.sharedfate.enchant;

import com.sharedfate.TestBootstrap;
import com.sharedfate.perk.effect.ToolCraftEffect;
import com.sharedfate.team.TeamState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** 「삽질의 대가」 팀의 삽에 검 마법부여가 붙는지 본다. */
class ShovelSwordEnchantingTest extends EnchantmentMenuFixture {
	/** 마법부여대에서 검이 받을 수 있는 것. 보물(수선·저주)은 탁자에 나오지 않는다. */
	private static final Set<String> SWORD_TABLE = Set.of("minecraft:sharpness", "minecraft:smite",
			"minecraft:bane_of_arthropods", "minecraft:knockback", "minecraft:fire_aspect", "minecraft:looting",
			"minecraft:sweeping_edge", "minecraft:unbreaking");
	/** 삽에만 붙는(검은 받지 못하는) 것. */
	private static final Set<String> SHOVEL_ONLY = Set.of("minecraft:efficiency", "minecraft:silk_touch",
			"minecraft:fortune");

	// ------------------------------------------------------------------ 순수 판정

	@Test
	void 대역_검은_삽의_마법부여_수치를_받고_원래_삽은_그대로다() {
		ItemStack shovel = new ItemStack(Items.WOODEN_SHOVEL);
		ItemStack standIn = ShovelSwordEnchanting.poolStack(shovel, true);

		assertTrue(standIn.is(ItemTags.SWORDS), "후보는 검으로 고른다");
		assertEquals(shovel.get(DataComponents.ENCHANTABLE), standIn.get(DataComponents.ENCHANTABLE),
				"나무 삽의 마법부여 수치(15)를 그대로 쓴다 — 철 검의 14 가 아니다");
		assertTrue(shovel.is(Items.WOODEN_SHOVEL));
		assertSame(shovel, ShovelSwordEnchanting.poolStack(shovel, false), "팀이 없으면 바닐라 그대로");
		ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
		assertSame(sword, ShovelSwordEnchanting.poolStack(sword, true), "삽이 아니면 그대로");
	}

	@Test
	void 모루는_팀의_삽에_검_책을_받고_삽_전용_책은_받지_않는다() {
		ItemStack shovel = new ItemStack(Items.DIAMOND_SHOVEL);
		Enchantment sharpness = enchantment(Enchantments.SHARPNESS);
		Enchantment efficiency = enchantment(Enchantments.EFFICIENCY);
		Enchantment unbreaking = enchantment(Enchantments.UNBREAKING);
		Enchantment protection = enchantment(Enchantments.PROTECTION);

		// 바닐라 답: 날카로움은 삽에 못 붙고 효율은 붙는다.
		assertFalse(sharpness.canEnchant(shovel));
		assertTrue(efficiency.canEnchant(shovel));

		assertTrue(ShovelSwordEnchanting.anvilAccepts(sharpness, shovel, false, true));
		assertFalse(ShovelSwordEnchanting.anvilAccepts(efficiency, shovel, true, true), "삽에만 붙는 책은 막는다");
		assertTrue(ShovelSwordEnchanting.anvilAccepts(unbreaking, shovel, true, true), "검도 받는 공용 책은 그대로");
		assertFalse(ShovelSwordEnchanting.anvilAccepts(protection, shovel, false, true));

		// 팀이 없으면 바닐라 답을 그대로 돌려준다.
		assertFalse(ShovelSwordEnchanting.anvilAccepts(sharpness, shovel, false, false));
		assertTrue(ShovelSwordEnchanting.anvilAccepts(efficiency, shovel, true, false));
		// 삽이 아니면 팀이어도 바닐라 답이다.
		ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
		bindItem(Items.IRON_PICKAXE);
		assertFalse(ShovelSwordEnchanting.anvilAccepts(sharpness, pickaxe, false, true));
	}

	@Test
	void 휩쓸기_날을_단_팀의_삽만_휩쓴다() {
		ItemStack plain = new ItemStack(Items.IRON_SHOVEL);
		ItemStack sweeping = new ItemStack(Items.IRON_SHOVEL);
		sweeping.enchant(holder(Enchantments.SWEEPING_EDGE), 3);
		ItemStack sharp = new ItemStack(Items.IRON_SHOVEL);
		sharp.enchant(holder(Enchantments.SHARPNESS), 5);

		assertTrue(ShovelSwordEnchanting.sweeps(sweeping, true));
		assertFalse(ShovelSwordEnchanting.sweeps(sweeping, false), "팀이 없으면 바닐라처럼 안 휩쓴다");
		assertFalse(ShovelSwordEnchanting.sweeps(plain, true), "휩쓸기 날이 없으면 안 휩쓴다");
		assertFalse(ShovelSwordEnchanting.sweeps(sharp, true));
	}

	@Test
	void 증강_정의와_팀_보유가_이어진다() {
		TeamState none = team();
		TeamState owner = team("sharedfate:shovel_master");

		assertFalse(ToolCraftEffect.SHOVEL_SWORD_ENCHANTING.heldBy(none));
		assertTrue(ToolCraftEffect.SHOVEL_SWORD_ENCHANTING.heldBy(owner));
		assertFalse(ToolCraftEffect.DIAMOND_TO_NETHERITE.heldBy(owner), "다른 표시와 섞이지 않는다");
		owner.perksEnabled = false;
		assertFalse(ToolCraftEffect.SHOVEL_SWORD_ENCHANTING.heldBy(owner), "증강을 끄면 꺼진다");
		assertFalse(ToolCraftEffect.SHOVEL_SWORD_ENCHANTING.heldBy(null));
	}

	/** 주입 자리마다 {@code require = 1} 이라 자리가 어긋나면 클래스를 읽는 순간 터진다. 붙었다면 처리기가 들어 있다. */
	@Test
	void 마법부여대_모루_휩쓸기_주입이_붙는다() {
		assertHandler(EnchantmentMenu.class, "swordPool");
		assertHandler(AnvilMenu.class, "shovelAsSword");
		assertHandler(AnvilMenu.class, "resendCost");
		assertHandler(Player.class, "shovelSweeps");
	}

	// ------------------------------------------------------------------ 바닐라 메뉴

	@Test
	void 팀의_삽은_마법부여대에서_검_후보만_나온다(@TempDir Path directory) throws Exception {
		try (var storage = new SavedDataStorage(directory, null, TestBootstrap.registries())) {
			TableLevel level = level();
			Player player = playerInTeam(storage, level, team("sharedfate:shovel_master"));
			Set<String> seen = clues(player, level, Items.DIAMOND_SHOVEL);

			assertFalse(seen.isEmpty(), "단서가 하나도 안 나왔다");
			assertTrue(SWORD_TABLE.containsAll(seen), "검 후보 밖의 것이 나왔다: " + seen);
			assertTrue(seen.stream().noneMatch(SHOVEL_ONLY::contains), "삽 후보가 남았다: " + seen);
			assertTrue(seen.stream().anyMatch(id -> !id.equals("minecraft:unbreaking")),
					"공용인 내구성만 나오면 검 후보로 바뀌었는지 알 수 없다: " + seen);
			assertEquals(clues(player, level, Items.DIAMOND_SWORD), seen,
					"같은 씨앗이면 다이아몬드 검과 똑같은 단서가 나와야 한다");
		}
	}

	@Test
	void 팀이_아니면_삽은_바닐라_삽_후보다(@TempDir Path directory) throws Exception {
		try (var storage = new SavedDataStorage(directory, null, TestBootstrap.registries())) {
			TableLevel level = level();
			Player player = playerInTeam(storage, level, team());
			Set<String> seen = clues(player, level, Items.DIAMOND_SHOVEL);

			assertTrue(seen.stream().anyMatch(SHOVEL_ONLY::contains), "바닐라 삽 후보가 안 나왔다: " + seen);
			assertTrue(seen.stream().noneMatch(id -> SWORD_TABLE.contains(id) && !id.equals("minecraft:unbreaking")),
					"팀이 아닌데 검 후보가 새었다: " + seen);
		}
	}

	@Test
	void 클라이언트_쪽에서는_팀을_묻지_않는다(@TempDir Path directory) throws Exception {
		try (var storage = new SavedDataStorage(directory, null, TestBootstrap.registries())) {
			TableLevel level = level();
			Player player = playerInTeam(storage, level, team("sharedfate:shovel_master"));
			assertTrue(ShovelSwordEnchanting.heldBy(player));
			setField(Level.class, level, "isClientSide", true);

			assertFalse(ShovelSwordEnchanting.heldBy(player), "클라이언트는 팀을 모르므로 판정하지 않는다");
			assertFalse(ShovelSwordEnchanting.heldBy(null));
		}
	}

	@Test
	void 누르면_삽에_검_마법부여가_붙는다(@TempDir Path directory) throws Exception {
		try (var storage = new SavedDataStorage(directory, null, TestBootstrap.registries())) {
			TableLevel level = level();
			Player player = playerInTeam(storage, level, team("sharedfate:shovel_master"));
			Set<String> applied = new HashSet<>();
			for (int seed = 0; seed < 30; seed++) {
				for (int slot = 0; slot < 3; slot++) {
					EnchantmentMenu menu = menu(player, level);
					menu.setData(3, seed);
					menu.getSlot(0).set(new ItemStack(Items.IRON_SHOVEL));
					menu.getSlot(1).set(new ItemStack(Items.LAPIS_LAZULI, 3));
					giveDiamonds(menu, 64);
					assertArrayEquals(new int[] {30, 30, 30}, menu.costs, "등급 30 규칙은 그대로다");

					assertTrue(menu.clickMenuButton(player, slot), seed + "·" + slot);

					ItemStack result = menu.getSlot(0).getItem();
					assertTrue(result.is(Items.IRON_SHOVEL), "삽은 삽 그대로다");
					assertTrue(result.isEnchanted());
					assertTrue(menu.getSlot(1).getItem().isEmpty(), "청금석 3개를 걷는다");
					for (var holder : result.getEnchantments().keySet()) {
						applied.add(holder.unwrapKey().orElseThrow().identifier().toString());
					}
				}
			}
			assertTrue(SWORD_TABLE.containsAll(applied), "검 후보 밖의 것이 붙었다: " + applied);
			assertTrue(applied.contains("minecraft:sharpness") || applied.contains("minecraft:smite")
					|| applied.contains("minecraft:bane_of_arthropods"), "피해 마법부여가 한 번도 안 붙었다: " + applied);
		}
	}

	// ------------------------------------------------------------------ 도움

	/** 씨앗 0~119 로 이 물건을 올렸을 때 세 칸 단서에 나온 인챈트. */
	private Set<String> clues(Player player, TableLevel level, Item item) {
		Set<String> seen = new LinkedHashSet<>();
		EnchantmentMenu menu = menu(player, level);
		for (int seed = 0; seed < 120; seed++) {
			menu.setData(3, seed);
			menu.getSlot(0).set(new ItemStack(item));
			assertArrayEquals(new int[] {30, 30, 30}, menu.costs);
			for (int clue : menu.enchantClue) {
				if (clue >= 0) {
					seen.add(((ResourceKey<?>) clueIds.get(clue)).identifier().toString());
				}
			}
			menu.getSlot(0).set(ItemStack.EMPTY);
		}
		return seen;
	}

	private static void assertHandler(Class<?> target, String handler) {
		boolean found = java.util.Arrays.stream(target.getDeclaredMethods())
				.map(Method::getName).anyMatch(name -> name.endsWith("sharedfate$" + handler));
		assertTrue(found, target.getSimpleName() + " 에 " + handler + " 가 없다");
	}
}
