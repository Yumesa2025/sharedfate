package com.sharedfate.enchant;

import com.sharedfate.TestBootstrap;
import com.sharedfate.net.ClientModGate;
import com.sharedfate.net.HandshakePayload;
import net.minecraft.core.HolderGetter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class FeatherFallingTest extends EnchantmentMenuFixture {
	private static final int SAMPLES = 20_000;
	private Method getList;
	private TableLevel world;

	@BeforeEach
	void prepare() throws Exception {
		world = level();
		getList = EnchantmentMenu.class.getDeclaredMethod("getEnchantmentList",
				HolderGetter.Provider.class, ItemStack.class, int.class, int.class);
		getList.setAccessible(true);
	}

	@SuppressWarnings("unchecked")
	private List<EnchantmentInstance> roll(EnchantmentMenu menu, ItemStack stack, int slot) throws Exception {
		return (List<EnchantmentInstance>) getList.invoke(menu, world.registryAccess(), stack, slot, 30);
	}

	private List<EnchantmentInstance> vanilla(ItemStack stack, int seed) {
		var random = RandomSource.create(seed);
		var result = EnchantmentHelper.selectEnchantment(random, stack, 30, tableSet.stream());
		if (stack.is(Items.BOOK) && result.size() > 1) result.remove(random.nextInt(result.size()));
		return result;
	}

	private static class Counts {
		final Map<String, Integer> counts = new TreeMap<>();
		int total;

		void record(List<EnchantmentInstance> list) {
			total += list.size();
			for (var entry : list) {
				String name = entry.enchantment().unwrapKey().orElseThrow().identifier().getPath();
				if (name.equals("feather_falling")) assertEquals(4, entry.level());
				counts.merge(name, 1, Integer::sum);
			}
		}

		double percent(String name) {
			return counts.getOrDefault(name, 0) * 100.0 / SAMPLES;
		}
	}

	@Test
	void 재질별_가벼운_착지_IV만_약_삼십_퍼센트로_늘어난다(@TempDir Path dir) throws Exception {
		try (var storage = new SavedDataStorage(dir, null, TestBootstrap.registries())) {
			var menu = menu(playerInTeam(storage, world, team()), world);
			var bonus = new EnchantmentInstance(holder(Enchantments.FEATHER_FALLING), 4);
			for (var item : List.of(Items.LEATHER_BOOTS, Items.CHAINMAIL_BOOTS, Items.COPPER_BOOTS,
					Items.IRON_BOOTS, Items.GOLDEN_BOOTS, Items.DIAMOND_BOOTS, Items.NETHERITE_BOOTS)) {
				bindItem(item);
				var stack = new ItemStack(item);
				var seeds = RandomSource.create(20261226L);
				var before = new Counts();
				var after = new Counts();
				for (int i = 0; i < SAMPLES; i++) {
					int seed = seeds.nextInt();
					menu.setData(3, seed);
					var original = vanilla(stack, seed);
					var actual = roll(menu, stack, 0);
					if (!original.equals(actual)) {
						assertFalse(original.isEmpty());
						assertFalse(original.contains(bonus));
						assertEquals(original, actual.subList(0, actual.size() - 1));
						assertEquals(bonus, actual.getLast());
					}
					before.record(original);
					after.record(actual);
				}
				System.out.printf("%s %.4f/%.4f %s%n", item, (double) before.total / SAMPLES,
						(double) after.total / SAMPLES, after.counts.keySet().stream()
								.map(k -> "%s %.3f/%.3f".formatted(k, before.percent(k), after.percent(k))).toList());
				double rate = after.percent("feather_falling");
				assertTrue(rate >= 25 && rate <= 35, item + " " + rate);
			}
		}
	}

	@Test
	void 다른_물건과_규칙을_끈_탁자는_그대로다(@TempDir Path dir) throws Exception {
		try (var storage = new SavedDataStorage(dir, null, TestBootstrap.registries())) {
			var player = playerInTeam(storage, world, team("sharedfate:shovel_master"));
			var active = menu(player, world);
			for (Item item : List.of(Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS,
					Items.DIAMOND_SWORD, Items.DIAMOND_PICKAXE, Items.DIAMOND_SHOVEL, Items.BOOK, Items.SHIELD)) {
				bindItem(item);
				var stack = new ItemStack(item);
				for (int seed = 0; seed < 100; seed++) {
					active.setData(3, seed);
					// 방패는 해금 전이고 삽은 검 후보를 쓴다.
					var expected = item == Items.SHIELD ? List.of() : vanilla(
							item == Items.DIAMOND_SHOVEL ? new ItemStack(Items.DIAMOND_SWORD) : stack, seed);
					assertEquals(expected, roll(active, stack, 0));
				}
			}
			setField(Level.class, world, "isClientSide", true);
			ClientModGate.resetClient();
			var disabled = menu(player, world);
			assertNull(((EnchantmentDiamondAccess) disabled).sharedfate$diamondContainer());
			for (Item item : List.of(Items.DIAMOND_BOOTS, Items.SHIELD, Items.DIAMOND_SHOVEL, Items.BOOK)) {
				bindItem(item);
				var stack = new ItemStack(item);
				for (int seed = 0; seed < 100; seed++) {
					disabled.setData(3, seed);
					assertEquals(vanilla(stack, seed), roll(disabled, stack, 0));
				}
			}
		}
	}

	@Test
	void 악수한_클라이언트와_서버는_같은_목록을_뽑는다(@TempDir Path dir) throws Exception {
		bindItem(Items.GOLDEN_BOOTS);
		try (var storage = new SavedDataStorage(dir, null, TestBootstrap.registries())) {
			var player = playerInTeam(storage, world, team());
			var server = menu(player, world);
			setField(Level.class, world, "isClientSide", true);
			ClientModGate.accept(HandshakePayload.current());
			var client = menu(player, world);
			var stack = new ItemStack(Items.GOLDEN_BOOTS);
			for (int seed = -50; seed < 50; seed++) {
				server.setData(3, seed);
				client.setData(3, seed);
				for (int slot = 0; slot < 3; slot++) {
					assertEquals(roll(server, stack, slot), roll(client, stack, slot));
				}
			}
		} finally {
			ClientModGate.resetClient();
		}
	}

	@Test
	void 세_칸의_단서와_다시_뽑은_목록이_실제_부여와_일치한다(@TempDir Path dir) throws Exception {
		bindItem(Items.DIAMOND_BOOTS);
		try (var storage = new SavedDataStorage(dir, null, TestBootstrap.registries())) {
			var player = playerInTeam(storage, world, team());
			for (int slot = 0; slot < 3; slot++) {
				boolean sawBonusClue = false;
				for (int seed = 0; seed < 100; seed++) {
					var menu = menu(player, world);
					menu.setData(3, seed);
					var stack = new ItemStack(Items.DIAMOND_BOOTS);
					menu.getSlot(0).set(stack);
					menu.getSlot(1).set(new ItemStack(Items.LAPIS_LAZULI, 3));
					giveDiamonds(menu, 64);
					assertArrayEquals(new int[]{30, 30, 30}, menu.costs);
					var list = roll(menu, stack, slot);
					assertEquals(list, roll(menu, stack, slot));
					var clue = clueIds.get(menu.enchantClue[slot]);
					int level = menu.levelClue[slot];
					assertTrue(list.stream().anyMatch(e -> e.enchantment().unwrapKey().orElseThrow().equals(clue)
							&& e.level() == level));
					if (clue.equals(Enchantments.FEATHER_FALLING) && list.size() > vanilla(stack, seed + slot).size()) {
						assertEquals(4, level);
						sawBonusClue = true;
					}
					assertTrue(menu.clickMenuButton(player, slot));
					var result = menu.getSlot(0).getItem().getEnchantments();
					assertEquals(list.size(), result.size());
					for (var e : list) assertEquals(e.level(), result.getLevel(e.enchantment()));
				}
				assertTrue(sawBonusClue);
			}
		}
	}
}
