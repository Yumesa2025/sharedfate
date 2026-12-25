package com.sharedfate.enchant;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.sharedfate.SharedFateMod;
import com.sharedfate.TestBootstrap;
import com.sharedfate.config.SharedFateConfig;
import com.sharedfate.inventory.ExpandedInventoryManager;
import com.sharedfate.perk.PerkRegistry;
import com.sharedfate.perk.PerkSetRegistry;
import com.sharedfate.team.TeamLookup;
import com.sharedfate.team.TeamManager;
import com.sharedfate.team.TeamState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.HolderSet;
import net.minecraft.core.IdMap;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EnchantingTableBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 마법부여대 시험에 쓰는 월드와 바닐라 태그.
 *
 * <h2>시험 환경에서 바닐라 후보 뽑기를 돌리는 법</h2>
 *
 * <p>시험 환경에는 태그가 묶여 있지 않다(「Tags not bound」). 바닐라는 후보를 아이템 태그
 * ({@code supported_items}·{@code primary_items})로, 배타 관계를 인챈트 태그로 가른다. 그래서
 * 마인크래프트 JAR 안의 <b>진짜 태그 파일</b>({@code data/minecraft/tags/...})을 읽어 풀고, 그 결과를
 * 쓰는 물건과 인챈트 홀더에만 잠깐 묶었다가 시험이 끝나면 되돌린다. 책장 판정의 블록 태그는
 * {@link EnchantmentTableRulesTest} 와 같은 방법으로 묶는다.
 *
 * <p>그러면 마법부여대의 슬롯 단서(clue)와 실제로 붙는 마법부여가 <b>바닐라 30레벨 뽑기 그대로</b>
 * 나온다 — 대역 검이 고른 후보가 바닐라 검 후보와 같은지까지 볼 수 있다.
 */
abstract class EnchantmentMenuFixture {
	private static final BlockPos TABLE = BlockPos.ZERO;
	private static SharedFateConfig previousConfig;

	/** 클라이언트의 {@code LocalPlayer} 처럼 {@code ServerPlayer} 가 아닌 사람. 생성자는 불리지 않는다. */
	private static final class HollowPlayer extends Player {
		private HollowPlayer() {
			super(null, null);
			throw new AssertionError("이 생성자는 절대 불리지 않습니다");
		}

		@Override
		public GameType gameMode() {
			return GameType.SURVIVAL;
		}
	}

	/** 책장 여섯 개를 두른 월드. 생성자는 불리지 않는다. */
	static final class TableLevel extends ServerLevel {
		Set<BlockPos> shelves;
		RegistryAccess testRegistries;
		RandomSource testRandom;

		private TableLevel() {
			super(null, null, null, null, null, null, null, false);
			throw new AssertionError("이 생성자는 절대 불리지 않습니다");
		}

		@Override
		public BlockState getBlockState(BlockPos pos) {
			return shelves.contains(pos) ? Blocks.BOOKSHELF.defaultBlockState() : Blocks.AIR.defaultBlockState();
		}

		@Override
		public RegistryAccess registryAccess() {
			return testRegistries;
		}

		@Override
		public RandomSource getRandom() {
			return testRandom;
		}

		@Override
		public void playSound(Entity entity, BlockPos pos, SoundEvent sound, SoundSource source,
				float volume, float pitch) {
		}
	}

	private final Map<Holder.Reference<?>, Object> savedTags = new HashMap<>();
	HolderSet.Named<Enchantment> tableSet;
	final List<Object> clueIds = new ArrayList<>();

	@BeforeAll
	static void setUp() {
		TestBootstrap.ensureInitialized();
		previousConfig = SharedFateMod.config;
		SharedFateMod.config = new SharedFateConfig();
	}

	@AfterAll
	static void tearDown() {
		SharedFateMod.config = previousConfig;
	}

	@BeforeEach
	void load() throws Exception {
		ExpandedInventoryManager.clearRuntimeState();
		PerkRegistry.loadBundled();
		PerkSetRegistry.loadBundled();
		EnchantmentDiamondCost.resetShown();
		bind(Blocks.BOOKSHELF.builtInRegistryHolder(), Set.of(BlockTags.ENCHANTMENT_POWER_PROVIDER));
		bind(Blocks.AIR.builtInRegistryHolder(), Set.of(BlockTags.ENCHANTMENT_POWER_TRANSMITTER));
		bindVanillaTags();
	}

	@AfterEach
	void clear() throws Exception {
		Field field = Holder.Reference.class.getDeclaredField("tags");
		field.setAccessible(true);
		for (var entry : savedTags.entrySet()) {
			field.set(entry.getKey(), entry.getValue());
		}
		savedTags.clear();
		TeamLookup.setServer(null);
		ExpandedInventoryManager.clearRuntimeState();
		PerkRegistry.clear();
		PerkSetRegistry.clear();
		EnchantmentDiamondCost.resetShown();
	}

	static TeamState team(String... perks) {
		TeamState state = TeamState.fresh(20);
		state.perksEnabled = true;
		state.ownedPerks.addAll(List.of(perks));
		return state;
	}

	private static HolderLookup.RegistryLookup<Enchantment> enchantments() {
		return TestBootstrap.registries().lookupOrThrow(Registries.ENCHANTMENT);
	}

	static Holder.Reference<Enchantment> holder(ResourceKey<Enchantment> key) {
		return enchantments().getOrThrow(key);
	}

	static Enchantment enchantment(ResourceKey<Enchantment> key) {
		return holder(key).value();
	}

	static EnchantmentMenu menu(Player player, TableLevel level) {
		return new EnchantmentMenu(1, player.getInventory(), ContainerLevelAccess.create(level, TABLE));
	}

	TableLevel level() throws Exception {
		TableLevel level = (TableLevel) unsafe().allocateInstance(TableLevel.class);
		level.shelves = new HashSet<>();
		for (BlockPos offset : EnchantingTableBlock.BOOKSHELF_OFFSETS.subList(0, EnchantmentTableRules.REQUIRED_SHELVES)) {
			level.shelves.add(TABLE.offset(offset));
		}
		level.testRegistries = registries();
		level.testRandom = RandomSource.create(20261106L);
		return level;
	}

	static void giveDiamonds(EnchantmentMenu menu, int count) {
		menu.getSlot(((EnchantmentDiamondAccess) menu).sharedfate$diamondMenuSlot())
				.set(new ItemStack(Items.DIAMOND, count));
	}

	static Player playerInTeam(SavedDataStorage storage, TableLevel level, TeamState state) throws Exception {
		var server = (MinecraftServer) unsafe().allocateInstance(DedicatedServer.class);
		setField(MinecraftServer.class, server, "savedDataStorage", storage);
		Player player = (Player) unsafe().allocateInstance(HollowPlayer.class);
		UUID id = UUID.randomUUID();
		setField(Entity.class, player, "uuid", id);
		setField(Entity.class, player, "level", level);
		setField(Entity.class, player, "random", RandomSource.create(20261106L));
		setField(Player.class, player, "abilities", new Abilities());
		setField(Player.class, player, "inventory", new Inventory(player, new EntityEquipment()));
		TeamManager.get(server).createTeam("삽", id, state);
		TeamLookup.setServer(server);
		return player;
	}

	// ------------------------------------------------------------------ 태그

	/**
	 * 바닐라 후보 뽑기가 묻는 태그만 진짜 태그 파일에서 풀어 묶는다.
	 *
	 * <ul>
	 *   <li>아이템 — 인챈트의 {@code supported_items}·{@code primary_items} 에 걸린 태그와 검·삽 태그.
	 *       시험에 쓰는 물건만 묶는다.</li>
	 *   <li>인챈트 — 배타 집합({@code exclusive_set})과 탁자 후보({@code in_enchanting_table}).
	 *       모든 인챈트 홀더에 묶는다(배타 판정이 후보 전부를 묻는다).</li>
	 * </ul>
	 */
	@SuppressWarnings("unchecked")
	private void bindVanillaTags() throws Exception {
		for (Item item : List.of(Items.WOODEN_SHOVEL, Items.IRON_SHOVEL, Items.DIAMOND_SHOVEL,
				Items.IRON_SWORD, Items.DIAMOND_SWORD)) {
			bindItem(item);
		}
		Set<TagKey<Enchantment>> enchantmentTags = new LinkedHashSet<>();
		enchantmentTags.add(EnchantmentTags.IN_ENCHANTING_TABLE);
		enchantments().listElements().forEach(holder ->
				holder.value().exclusiveSet().unwrapKey().ifPresent(enchantmentTags::add));
		// 조회기의 순회 순서는 실행마다 달라질 수 있으므로 태그 파일 순으로 가중치 추첨을 한다.
		List<Holder<Enchantment>> table = new ArrayList<>();
		for (String id : resolve("enchantment", EnchantmentTags.IN_ENCHANTING_TABLE.location())) {
			table.add(holder(ResourceKey.create(Registries.ENCHANTMENT, Identifier.parse(id))));
		}
		enchantments().listElements().forEach(holder -> {
			String id = holder.key().identifier().toString();
			Set<TagKey<Enchantment>> tags = new HashSet<>();
			for (TagKey<Enchantment> tag : enchantmentTags) {
				if (tagContains("enchantment", tag.location(), id)) tags.add(tag);
			}
			try {
				bind(holder, tags);
			} catch (Exception error) {
				throw new AssertionError(error);
			}
		});
		assertTrue(table.size() > 20, "탁자 후보를 태그 파일에서 읽지 못했다: " + table.size());
		Constructor<?> constructor = HolderSet.Named.class.getDeclaredConstructor(HolderOwner.class, TagKey.class);
		constructor.setAccessible(true);
		tableSet = (HolderSet.Named<Enchantment>) constructor.newInstance(null, EnchantmentTags.IN_ENCHANTING_TABLE);
		Method bind = HolderSet.Named.class.getDeclaredMethod("bind", List.class);
		bind.setAccessible(true);
		bind.invoke(tableSet, table);
	}

	/** 이 물건이 든 아이템 태그를 진짜 태그 파일에서 풀어 묶는다. */
	void bindItem(Item item) {
		Set<TagKey<Item>> candidates = new LinkedHashSet<>(List.of(ItemTags.SWORDS, ItemTags.SHOVELS, ItemTags.FOOT_ARMOR));
		enchantments().listElements().forEach(holder -> {
			holder.value().definition().supportedItems().unwrapKey().ifPresent(candidates::add);
			holder.value().definition().primaryItems().flatMap(HolderSet::unwrapKey).ifPresent(candidates::add);
		});
		var holder = item.builtInRegistryHolder();
		if (savedTags.containsKey(holder)) return;
		String id = holder.key().identifier().toString();
		Set<TagKey<Item>> tags = new HashSet<>();
		for (TagKey<Item> tag : candidates) {
			if (tagContains("item", tag.location(), id)) tags.add(tag);
		}
		try {
			bind(holder, tags);
		} catch (Exception error) {
			throw new AssertionError(error);
		}
	}

	private final Map<String, Set<String>> resolved = new HashMap<>();

	/** {@code data/<ns>/tags/<kind>/<path>.json} 을 끝까지 풀어 {@code id} 가 들었는지. */
	private boolean tagContains(String kind, Identifier tag, String id) {
		return resolve(kind, tag).contains(id);
	}

	private Set<String> resolve(String kind, Identifier tag) {
		String key = kind + "|" + tag;
		Set<String> cached = resolved.get(key);
		if (cached != null) return cached;
		Set<String> values = new LinkedHashSet<>();
		resolved.put(key, values);
		String path = "data/" + tag.getNamespace() + "/tags/" + kind + "/" + tag.getPath() + ".json";
		try (InputStream in = EnchantmentMenuFixture.class.getClassLoader().getResourceAsStream(path)) {
			if (in == null) return values;
			var json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
			for (JsonElement entry : json.getAsJsonArray("values")) {
				String value = entry.isJsonObject() ? entry.getAsJsonObject().get("id").getAsString() : entry.getAsString();
				if (value.startsWith("#")) values.addAll(resolve(kind, Identifier.parse(value.substring(1))));
				else values.add(Identifier.parse(value).toString());
			}
		} catch (Exception error) {
			throw new AssertionError(path, error);
		}
		return values;
	}

	private void bind(Holder.Reference<?> holder, Set<?> tags) throws Exception {
		Field field = Holder.Reference.class.getDeclaredField("tags");
		field.setAccessible(true);
		savedTags.putIfAbsent(holder, field.get(holder));
		field.set(holder, new it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet<>(Set.copyOf(tags)));
	}

	/**
	 * 인챈트 등록부만 아는 {@link RegistryAccess}. {@link EnchantmentTableRulesTest} 의 것에
	 * 탁자 후보 태그({@code #in_enchanting_table})를 더했다. 단서 번호는 {@link #clueIds} 에 쌓인다.
	 */
	private RegistryAccess registries() {
		var lookup = enchantments();
		clueIds.clear();
		IdMap<?> idMap = (IdMap<?>) Proxy.newProxyInstance(IdMap.class.getClassLoader(), new Class<?>[] {IdMap.class},
				(proxy, method, args) -> switch (method.getName()) {
					case "getId" -> {
						Object key = ((Holder<?>) args[0]).unwrapKey().orElseThrow();
						if (!clueIds.contains(key)) clueIds.add(key);
						yield clueIds.indexOf(key);
					}
					case "hashCode" -> System.identityHashCode(proxy);
					case "equals" -> proxy == args[0];
					case "toString" -> "시험용 IdMap";
					default -> throw new UnsupportedOperationException(method.getName());
				});
		Registry<?> registry = (Registry<?>) Proxy.newProxyInstance(Registry.class.getClassLoader(),
				new Class<?>[] {Registry.class}, (proxy, method, args) -> switch (method.getName()) {
					case "get" -> {
						if (args[0] instanceof ResourceKey<?> key) {
							yield lookup.get(ResourceKey.create(Registries.ENCHANTMENT, key.identifier()));
						}
						if (args[0] instanceof Identifier id) {
							yield lookup.get(ResourceKey.create(Registries.ENCHANTMENT, id));
						}
						if (args[0] instanceof TagKey<?> tag) {
							yield tag.equals(EnchantmentTags.IN_ENCHANTING_TABLE) ? Optional.of(tableSet) : Optional.empty();
						}
						throw new UnsupportedOperationException("get " + args[0]);
					}
					case "asHolderIdMap" -> idMap;
					case "hashCode" -> System.identityHashCode(proxy);
					case "equals" -> proxy == args[0];
					case "toString" -> "시험용 인챈트 등록부";
					default -> throw new UnsupportedOperationException(method.getName());
				});
		return (RegistryAccess) Proxy.newProxyInstance(RegistryAccess.class.getClassLoader(),
				new Class<?>[] {RegistryAccess.class}, (proxy, method, args) -> switch (method.getName()) {
					case "lookupOrThrow" -> registry;
					case "lookup" -> Optional.of(registry);
					case "hashCode" -> System.identityHashCode(proxy);
					case "equals" -> proxy == args[0];
					case "toString" -> "시험용 RegistryAccess";
					default -> throw new UnsupportedOperationException(method.getName());
				});
	}

	static void setField(Class<?> owner, Object target, String name, Object value) throws Exception {
		Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	private static sun.misc.Unsafe unsafe() throws Exception {
		Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
		field.setAccessible(true);
		return (sun.misc.Unsafe) field.get(null);
	}
}
