package com.sharedfate.ops;

import com.sharedfate.TestBootstrap;
import com.sharedfate.perk.*;
import com.sharedfate.sync.RunBonuses;
import com.sharedfate.team.TeamState;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerTickRateManager;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class OpsPerkRulesTest {
	private static final Set<String> MULTI = Set.of("shifting_home", "rooted_feet", "staggered_swap",
			"swap_bomb", "rally_point", "swap_exempt", "paired_mining", "rally_shard",
			"king_and_subjects", "shared_pickaxe", "shared_fate_bond", "sanctuary",
			"in_step", "shield_wall", "ripple", "rotating_buff");
	private final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID(), d = UUID.randomUUID();
	private final OpsRun run = new OpsRun(new OpsFiles.Assignment("test", 0, List.of(a, b, c, d), OpsOptions.defaults(20)), 101, 0);
	private TeamState state;

	@BeforeAll static void bootstrap() { TestBootstrap.ensureInitialized(); }

	// 서버를 띄우지 않고 운영 회차의 시작 명단과 판정만 연결한다.
	private static Object blank(Class<?> type) throws Exception {
		var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
		field.setAccessible(true);
		return ((sun.misc.Unsafe) field.get(null)).allocateInstance(type);
	}

	private static void set(Class<?> type, Object target, String name, Object value) throws Exception {
		var field = type.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	@BeforeEach void setup() throws Exception {
		PerkRegistry.loadBundled();
		state = TeamState.fresh(20);
		state.runStarted = true;
		state.positionSwapIntervalTicks = 1200;
		Object ops = blank(OpsServer.class);
		set(OpsServer.class, ops, "run", run);
		set(OpsServer.class, null, "active", ops);
		OpsMode.enabled = true;
	}

	@AfterEach void reset() throws Exception {
		OpsMode.enabled = false;
		set(OpsServer.class, null, "active", null);
		PerkChoiceSession.reset();
		PerkRegistry.clear();
	}

	@Test void 회차_경험치() {
		assertEquals(1, RunBonuses.experienceMultiplier(101, 3));
		OpsMode.enabled = false;
		assertEquals(4, RunBonuses.experienceMultiplier(101, 3));
	}

	@Test void 회차_조각() {
		assertFalse(RunBonuses.grantShardOnce(state, 101, 5, () -> fail()));
		OpsMode.enabled = false;
		assertTrue(RunBonuses.grantShardOnce(state, 101, 5, () -> {}));
	}

	private static Perk perk(String id) {
		return PerkRegistry.byId("sharedfate:" + id).orElseThrow();
	}

	@Test void 시작_명단으로_일반_후보를_거른다() {
		run.start(Map.of(a, "A"), 1);
		var pool = PerkRegistry.candidates(state);
		assertFalse(pool.contains(perk("legacy")));
		for (String id : MULTI) assertFalse(pool.contains(perk(id)), id);
		for (String id : List.of("sweeping_edge", "bodyguard")) assertTrue(pool.contains(perk(id)), id);
		OpsMode.enabled = false;
		assertEquals(PerkRegistry.all(), PerkRegistry.candidates(state));
	}

	@Test void 본인_피격에도_발동하는_증강은_혼자서도_뽑는다() {
		run.start(Map.of(a, "A"), 1);
		var pool = PerkRegistry.candidates(state);
		for (String id : List.of("shared_suffering", "riposte")) {
			assertTrue(pool.contains(perk(id)));
			var hurt = com.sharedfate.perk.effect.OnTeamHurtEffect.class;
			assertTrue(perk(id).effects().stream().filter(hurt::isInstance)
					.map(hurt::cast).findFirst().orElseThrow().includesVictim());
		}
	}

	@Test void 두_명부터_네_명까지_함께_쓰는_증강이_나온다() {
		for (var online : List.of(Map.of(a, "A", b, "B"), Map.of(a, "A", b, "B", c, "C"),
				Map.of(a, "A", b, "B", c, "C", d, "D"))) {
			run.start(online, 1);
			assertEquals(online.size(), OpsServer.dragonPartySize(0));
			var pool = PerkRegistry.candidates(state);
			for (String id : MULTI) assertTrue(pool.contains(perk(id)), id);
			assertFalse(pool.contains(perk("legacy")));
		}
		state.positionSwapIntervalTicks = 0;
		assertFalse(PerkRegistry.candidates(state).contains(perk("swap_exempt")));
	}

	@Test void 혼자서는_구간과_다시뽑기와_덤과_환골탈태에_다인용이_없다() {
		run.start(Map.of(a, "A"), 1);
		var pool = PerkRegistry.candidates(state);
		var satisfied = PerkSwapRules.satisfiedRequirements(state);
		var excluded = MULTI.stream().map(id -> perk(id).id()).toList();
		for (int seed = 0; seed < 1024; seed++) {
			var random = RandomSource.create(seed);
			state.ownedPerks.clear();
			int level = 5 * (1 + seed % 8);
			for (var rarity : PerkRarity.GRADES) {
				var first = PerkDraft.drawFor(rarity, level, pool, List.of(), satisfied, random, 3);
				var next = PerkDraft.drawFor(rarity, level, pool, List.of(), first, satisfied, random, 3);
				var both = new HashSet<>(first);
				both.addAll(next);
				assertEquals(6, both.size());
				assertTrue(Collections.disjoint(excluded, both));
				for (String id : both) assertEquals(rarity, PerkRegistry.byId(id).orElseThrow().rarity());
			}
			assertEquals(2, PerkGambler.grantOnChoice(null, null, state, perk("gambler"), random));
			for (String id : List.of("hidden_talent", "blessing_of_heaven"))
				assertEquals(1, PerkRarityGrant.grantOnChoice(null, null, state, perk(id), random));
			assertTrue(Collections.disjoint(excluded, state.ownedPerks));
			var rebirth = perk("golden_rebirth");
			state.ownedPerks.add(rebirth.id());
			assertEquals(5, PerkRarityReroll.rerollOnChoice(null, null, state, rebirth, random));
			assertTrue(Collections.disjoint(excluded, state.ownedPerks));
		}
	}

	@Test void 덤에도_같은_제외를_적용한다() {
		run.start(Map.of(a, "A"), 1);
		for (Perk p : PerkRegistry.all()) {
			if (!MULTI.contains(p.id().substring("sharedfate:".length())) && !p.id().equals("sharedfate:legacy"))
				state.ownedPerks.add(p.id());
		}
		var random = RandomSource.create(7);
		assertEquals(0, PerkGambler.grantOnChoice(null, null, state, perk("gambler"), random));
		for (String id : List.of("hidden_talent", "blessing_of_heaven"))
			assertEquals(0, PerkRarityGrant.grantOnChoice(null, null, state, perk(id), random));
	}

	@Test void 환골탈태도_교환_설정을_따른다() {
		run.start(Map.of(a, "A", b, "B"), 1);
		state.positionSwapIntervalTicks = 0;
		for (boolean enabled : List.of(true, false)) {
			OpsMode.enabled = enabled;
			state.ownedPerks.clear();
			for (Perk p : PerkRegistry.all()) state.ownedPerks.add(p.id());
			PerkRarityReroll.rerollOnChoice(null, null, state, perk("golden_rebirth"), RandomSource.create(1));
			assertEquals(!enabled, state.ownedPerks.contains("sharedfate:swap_exempt"));
		}
	}

	@Test void 판정하면_선택을_닫고_다시_열지_않는다() throws Exception {
		run.start(Map.of(a, "A"), 1);
		var ctor = Class.forName(PerkChoiceSession.class.getName() + "$State").getDeclaredConstructors()[0];
		ctor.setAccessible(true);
		var server = (MinecraftServer) blank(DedicatedServer.class);
		var ticks = new ServerTickRateManager(server) {
			boolean frozen;
			@Override public void setFrozen(boolean value) { frozen = value; }
		};
		set(MinecraftServer.class, server, "tickRateManager", ticks);
		for (String outcome : List.of("clear", "wipe", "abandoned", "reset")) {
			run.result = null;
			set(PerkChoiceSession.class, null, "state", ctor.newInstance(a, 5, false, 100));
			ticks.setFrozen(true);
			run.finish("test", "v", outcome, 2, null, 0, 1L, List.of());
			OpsMode.enabled = false;
			PerkChoiceSession.tick(null);
			assertTrue(PerkChoiceSession.isActive());
			OpsMode.enabled = true;
			PerkManager.tick(server);
			assertFalse(ticks.frozen, outcome);
			assertFalse(PerkChoiceSession.isActive());
			for (int i = 0; i < 40; i++) PerkManager.tick(server);
			assertEquals(PerkManager.OpenResult.NOTHING_PENDING, PerkManager.openOffer(null));
		}
	}

	@Test void 직접_선택과_시간초과_선택만_기록하고_덤의_주인은_제외한다() {
		run.start(Map.of(a, "A", b, "B"), 1);
		String direct = "sharedfate:light_step", auto = "sharedfate:rotating_buff", bonus = "sharedfate:bodyguard";
		state.ownedPerks.addAll(List.of(direct, auto, bonus));
		state.perkOwners.put(direct, a);
		run.choice(state, direct, a, 5, 100, null);
		var offer = new PendingOffer(10, Optional.of(b), List.of(auto));
		state.perkOwners.put(auto, b);
		run.choice(state, auto, offer.chooser().orElse(null), offer.milestone(), 200, null);
		state.perkOwners.put(bonus, a);
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run), OpsRun.class);
		var first = OpsServer.resultPerk(restored, direct);
		assertEquals(a, first.chosen_by());
		assertEquals(OpsRun.timestamp(100), first.chosen_at());
		assertEquals(5, first.chosen_level());
		assertEquals(PerkRegistry.byId(direct).orElseThrow().name(), first.name_ko());
		var second = OpsServer.resultPerk(restored, auto);
		assertEquals(b, second.chosen_by());
		assertEquals(10, second.chosen_level());
		assertEquals(OpsRun.timestamp(200), second.chosen_at());
		var extra = OpsServer.resultPerk(restored, bonus);
		assertNull(extra.chosen_by());
		assertNull(extra.chosen_at());
		assertNull(extra.chosen_level());
	}

	@Test void 진행_중인_팀의_다시뽑기만_센다() {
		OpsServer.rerolled(a);
		run.start(Map.of(a, "A"), 1);
		OpsServer.rerolled(b);
		OpsServer.rerolled(a);
		OpsServer.rerolled(a);
		run.finish("s", "v", "clear", 10, null, 5, 0L, List.of());
		OpsServer.rerolled(a);
		assertEquals(2, run.rerollsUsed);
		assertEquals(2, run.result.rerolls_used());
		assertFalse(run.result.per_player().getFirst().died());
	}

	@Test void 환골탈태_선택은_남고_같은_증강을_다시_받아도_예전_선택은_사라진다() {
		run.start(Map.of(a, "A", b, "B"), 1);
		var rebirth = perk("golden_rebirth");
		for (Perk p : PerkRegistry.all()) state.ownedPerks.add(p.id());
		String old = perk("swap_exempt").id();
		run.choice(state, old, a, 5, 100, null);
		state.perkOwners.put(old, a);
		PerkRarityReroll.rerollOnChoice(null, null, state, rebirth, RandomSource.create(1));
		assertTrue(state.ownedPerks.contains(old));
		assertTrue(state.perkOwners.isEmpty());
		run.choice(state, rebirth.id(), b, 30, 200, rebirth.id());
		assertNull(OpsServer.resultPerk(run, old).chosen_by());

		String next = perk("light_step").id();
		state.ownedPerks.add(next);
		run.choice(state, next, a, 35, 300, null);
		var restored = OpsConfig.JSON.fromJson(OpsConfig.JSON.toJson(run), OpsRun.class);
		var chosen = OpsServer.resultPerk(restored, rebirth.id());
		assertEquals(b, chosen.chosen_by());
		assertEquals(30, chosen.chosen_level());
		assertEquals(OpsRun.timestamp(200), chosen.chosen_at());
		assertNull(OpsServer.resultPerk(restored, old).chosen_by());
		assertEquals(a, OpsServer.resultPerk(restored, next).chosen_by());
	}
}
