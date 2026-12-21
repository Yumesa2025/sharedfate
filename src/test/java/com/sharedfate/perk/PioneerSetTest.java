package com.sharedfate.perk;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sharedfate.TestBootstrap;
import com.sharedfate.perk.effect.SmeltingSpeedEffect;
import com.sharedfate.perk.effect.VillagerTradeEffect;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PioneerSetTest {
	@Test
	void 개척과_세_증강은_풀에서_제외된다() {
		PerkRegistry.loadBundled();
		for (String id : List.of("fortress_finder", "village_finder", "ruin_appraiser")) {
			assertTrue(PerkRegistry.byId("sharedfate:" + id).isEmpty());
		}
		assertTrue(java.util.Arrays.stream(PerkSetType.values()).noneMatch(type -> type.id().equals("pioneer")));
	}


	@BeforeAll
	static void bootstrap() {
		TestBootstrap.ensureInitialized();
	}

	@AfterEach
	void 정리() {
		PerkRegistry.clear();
		PerkSetRegistry.clear();
	}

	@Test
	void 굽는_시간은_나눈_뒤_올림이고_1틱은_남는다() {
		// 바닐라가 speedMultiplier 를 먹일 때와 같은 셈이다.
		assertEquals(100, PerkSmelting.reducedCookTime(200, 2.0));
		assertEquals(50, PerkSmelting.reducedCookTime(100, 2.0));
		assertEquals(5, PerkSmelting.reducedCookTime(9, 2.0), "9 / 2 = 4.5 → 올림 5");
		assertEquals(1, PerkSmelting.reducedCookTime(1, 2.0), "1틱은 더 줄일 수 없다");
		assertEquals(1, PerkSmelting.reducedCookTime(4, 100.0), "0틱이 되면 굽는 단계가 사라진다");
		assertEquals(200, PerkSmelting.reducedCookTime(200, 1.0), "1배면 손대지 않는다");
		assertEquals(200, PerkSmelting.reducedCookTime(200, 0.0), "못 믿을 값이면 그대로");
		assertEquals(200, PerkSmelting.reducedCookTime(200, Double.NaN));
		assertEquals(400, PerkSmelting.reducedCookTime(200, 0.5), "느려지는 정의도 쓸 수 있다");
	}

	@Test
	void 굽는_속도_정의는_범위를_지킨다() {
		assertInstanceOf(SmeltingSpeedEffect.class, smelting(2.0));
		assertNull(smelting(0.0), "0 이면 굽는 시간을 0 으로 나누게 된다");
		assertNull(smelting(-1.0));
		assertNull(smelting(1000.0), "상한을 넘으면 정의를 버린다");
	}

	// ------------------------------------------------------------------ 흥정의 달인

	@Test
	void 주민_거래_정의는_셋을_모두_요구한다() {
		assertInstanceOf(VillagerTradeEffect.class, trade("""
				{ "type": "villager_trade", "price_discount": 0.15,
				  "restock_speed": 2.0, "experience_multiplier": 0.5 }
				"""));
		assertNull(trade("""
				{ "type": "villager_trade", "restock_speed": 2.0, "experience_multiplier": 0.5 }
				"""), "이득만 적힌 정의를 만들 수 없게 셋 다 필수다");
		assertNull(trade("""
				{ "type": "villager_trade", "price_discount": 0.99,
				  "restock_speed": 2.0, "experience_multiplier": 0.5 }
				"""), "공짜가 되는 비율은 받지 않는다");
	}

	/** 영웅의 증표와 같은 셈이다 — 원가에 비율을 곱해 내림하고, 0 이 되면 1 로 올린다. */
	@Test
	void 값_깎기는_원가에_비례하고_최소_1이다() {
		// 원가 6 에 15% 면 0.9 라 내림하면 0 이다. 그때 1 을 깎는 것이 바닐라의 규칙이다.
		assertEquals(1, discount(6, 0.15), "0 이 되면 1 로 올린다");
		assertEquals(4, discount(32, 0.15), "32 × 0.15 = 4.8 → 내림 4");
		assertEquals(9, discount(64, 0.15), "64 × 0.15 = 9.6 → 내림 9");
		assertEquals(1, discount(1, 0.15), "가장 싼 거래도 1 은 깎인다");
	}

	@Test
	void 재입고_대기는_나눈_뒤_올림이고_1틱은_남는다() {
		assertEquals(6000L, PerkVillagerTrades.reducedRestockTicks(12000L, 2.0));
		assertEquals(1200L, PerkVillagerTrades.reducedRestockTicks(2400L, 2.0));
		assertEquals(12000L, PerkVillagerTrades.reducedRestockTicks(12000L, 1.0), "1배면 그대로");
		assertEquals(1L, PerkVillagerTrades.reducedRestockTicks(10L, 100.0),
				"0 이 되면 주민이 틱마다 재입고를 시도한다");
		assertEquals(12000L, PerkVillagerTrades.reducedRestockTicks(12000L, 0.0),
				"못 믿을 값이면 바닐라 그대로");
	}

	@Test
	void 흥정의_달인의_값이_정의와_같다() {
		PerkRegistry.loadBundled();

		VillagerTradeEffect effect = null;
		for (PerkEffect candidate
				: PerkRegistry.byId("sharedfate:haggling_master").orElseThrow().effects()) {
			if (candidate instanceof VillagerTradeEffect found) {
				effect = found;
			}
		}
		assertNotNull(effect);
		assertEquals(0.3, effect.priceDiscount(), 1.0e-9, "가격 30% 감소");
		assertEquals(5.0, effect.restockSpeed());
		assertEquals(1.0, effect.experienceMultiplier());
		var perk = PerkRegistry.byId("sharedfate:haggling_master").orElseThrow();
		assertEquals(PerkRarity.GOLD, perk.rarity());
		assertTrue(perk.setTypes().isEmpty());
		assertEquals(2.0, assertInstanceOf(SmeltingSpeedEffect.class, perk.effects().getLast()).multiplierFor());
	}

	// ------------------------------------------------------------------ 도우미

	private static PerkEffect smelting(double multiplier) {
		JsonObject json = new JsonObject();
		json.addProperty("type", "smelting_speed");
		json.addProperty("multiplier", multiplier);
		return PerkEffectType.SMELTING_SPEED.create("sharedfate:test", 0, json);
	}

	private static PerkEffect trade(String json) {
		return PerkEffectType.VILLAGER_TRADE.create("sharedfate:test", 0, parse(json));
	}

	private static int discount(int baseCount, double rate) {
		return PerkVillagerTrades.discountFor(
				new net.minecraft.world.item.trading.MerchantOffer(
						new net.minecraft.world.item.trading.ItemCost(
								net.minecraft.world.item.Items.EMERALD, baseCount),
						new net.minecraft.world.item.ItemStack(
								net.minecraft.world.item.Items.DIAMOND, 1),
						16, 2, 0.05F),
				rate);
	}

	private static JsonObject parse(String json) {
		return JsonParser.parseString(json).getAsJsonObject();
	}
}
