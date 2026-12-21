package com.sharedfate.ops;

import com.sharedfate.TestBootstrap;
import com.sharedfate.perk.PerkHolderManager;
import com.sharedfate.perk.PerkRegistry;
import com.sharedfate.perk.effect.AttributeEffect;
import com.sharedfate.perk.effect.HolderEffect;
import org.junit.jupiter.api.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class OpsHolderTest {
	private final boolean previous = OpsMode.enabled;
	private final UUID a = UUID.randomUUID(), b = UUID.randomUUID();
	private final OpsRun run = new OpsRun(new OpsFiles.Assignment("abc", 0, List.of(a, b), OpsOptions.defaults(20)), 1, 0);
	private String saved;

	@BeforeAll static void load() {
		TestBootstrap.ensureInitialized();
		PerkRegistry.loadBundled();
	}

	@AfterAll static void clear() { PerkRegistry.clear(); }

	@BeforeEach void start() {
		OpsMode.enabled = true;
		run.start(Map.of(a, "Steve", b, "Alex"), 1);
	}

	@AfterEach void restore() { OpsMode.enabled = previous; }

	private void assign(String id, UUID holder) {
		OpsServer.recordHolder(run, id, holder, () -> saved = OpsConfig.JSON.toJson(run));
	}

	@Test void 전원_이탈과_재시작_뒤에도_마지막_보유자를_쓴다() {
		for (String name : List.of("rotating_buff", "king_and_subjects", "shared_pickaxe", "bodyguard")) {
			String id = "sharedfate:" + name;
			if (name.equals("rotating_buff")) assign(id, a);
			assign(id, b);
			assign(id, null);
			assertNotNull(saved);
			var restored = OpsConfig.JSON.fromJson(saved, OpsRun.class);
			restored.restoreOffline();
			restored.finish("s", "v", "abandoned", 1000, restored.abandonedBy(), 5, 42L,
					List.of(OpsServer.resultPerk(restored, id)));
			var result = OpsConfig.JSON.toJsonTree(restored.result).getAsJsonObject();
			assertEquals(b.toString(), result.getAsJsonArray("perks").get(0).getAsJsonObject().get("holder").getAsString());
		}
	}

	@Test void 일반_증강은_이전_기록이_있어도_보유자가_없다() {
		String id = "sharedfate:light_step";
		run.holders.put(id, a);
		var perk = OpsServer.resultPerk(run, id);
		assertTrue(OpsConfig.JSON.toJsonTree(perk).getAsJsonObject().get("holder").isJsonNull());
	}

	@Test void 운영_모드가_아니면_보유자를_저장하지_않는다() {
		OpsMode.enabled = false;
		assign("sharedfate:rotating_buff", a);
		assertNull(saved);
		assertTrue(run.holders.isEmpty());
	}

	@Test void 주인이_나가도_대가와_가호_단계를_유지한다() {
		for (String id : List.of("sharedfate:king_and_subjects", "sharedfate:shared_pickaxe")) {
			var effect = assertInstanceOf(HolderEffect.class, PerkRegistry.byId(id).orElseThrow().effects().getFirst());
			OpsMode.enabled = true;
			UUID holder = PerkHolderManager.fixedHolder(effect, a, List.of(b));
			assertEquals(a, holder);
			for (var mode : HolderEffect.HolderMode.values()) {
				assertEquals(mode == HolderEffect.HolderMode.EVERYONE ? HolderEffect.Branch.HOLDER
						: HolderEffect.Branch.OTHERS, effect.branchFor(b.equals(holder), mode));
			}
			assertEquals(-0.15, assertInstanceOf(AttributeEffect.class, effect.onOthers().getFirst()).amount());
			OpsMode.enabled = false;
			assertNull(PerkHolderManager.fixedHolder(effect, a, List.of(b)));
		}
	}
}
