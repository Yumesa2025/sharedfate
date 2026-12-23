package com.sharedfate.perk;

import com.google.gson.JsonParser;
import com.sharedfate.TestBootstrap;
import com.sharedfate.client.perk.ClientPerkFeatures;
import com.sharedfate.net.PerkClientFeaturesPayload;
import com.sharedfate.team.TeamState;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MiningAuditRegressionTest {
	@BeforeAll
	static void init() {
		TestBootstrap.ensureInitialized();
	}

	@AfterEach
	void reset() {
		PerkRegistry.clear();
		ClientPerkFeatures.clear();
	}

	@Test
	void 섬세한_손길과_고대_잔해만_추가_추첨에서_제외한다() {
		var pick = new ItemStack(Items.DIAMOND_PICKAXE);
		var ore = Blocks.DIAMOND_ORE.defaultBlockState();
		var debris = Blocks.ANCIENT_DEBRIS.defaultBlockState();
		var registry = TestBootstrap.registries().lookupOrThrow(Registries.ENCHANTMENT);
		assertTrue(PerkBlockBreaks.allowsBonus(ore, pick));
		assertFalse(PerkBlockBreaks.allowsBonus(debris, pick));
		pick.enchant(registry.getOrThrow(Enchantments.FORTUNE), 3);
		assertTrue(PerkBlockBreaks.allowsBonus(ore, pick));
		assertFalse(PerkBlockBreaks.allowsBonus(debris, pick));
		var silk = new ItemStack(Items.DIAMOND_PICKAXE);
		silk.enchant(registry.getOrThrow(Enchantments.SILK_TOUCH), 1);
		assertFalse(PerkBlockBreaks.allowsBonus(ore, silk));
		assertFalse(PerkBlockBreaks.allowsBonus(Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState(), silk));
	}

	@Test
	void 스폰_보호와_모험_제한을_모두_통과해야_한다() {
		assertTrue(PerkBlockBreaks.permitsExtra(true, false));
		assertFalse(PerkBlockBreaks.permitsExtra(false, false));
		assertFalse(PerkBlockBreaks.permitsExtra(true, true));
		assertFalse(PerkBlockBreaks.permitsExtra(false, true));
	}

	@Test
	void 제거_실패와_크리에이티브는_대체품과_경험치도_없다() {
		Runnable forbidden = () -> fail("보상이 지급됐다");
		assertFalse(PerkBlockBreaks.finishExtra(false, false, forbidden, forbidden));
		assertTrue(PerkBlockBreaks.finishExtra(true, true, forbidden, forbidden));
	}

	@Test
	void 함께_캔_두_칸의_아이템과_경험치를_각각_한_번씩_처리한다() {
		var calls = new ArrayList<String>();
		for (int i = 0; i < 2; i++) {
			assertTrue(PerkBlockBreaks.finishExtra(true, false,
					() -> calls.add("아이템"), () -> calls.add("경험치")));
		}
		assertEquals(List.of("아이템", "경험치", "아이템", "경험치"), calls);
	}

	@Test
	void 광맥_감각은_통신_후에도_같은_태그와_배율을_쓰고_해제된다() {
		PerkRegistry.loadBundled();
		TeamState team = TeamState.fresh(20.0F);
		team.perksEnabled = true;
		team.ownedPerks.add("sharedfate:vein_sense");
		var sent = PerkClientRules.featuresOf(team);
		var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
		try {
			PerkClientFeaturesPayload.CODEC.encode(buf, sent);
			var received = PerkClientFeaturesPayload.CODEC.decode(buf);
			assertEquals(sent, received);
			assertEquals(List.of(Identifier.withDefaultNamespace("dirt")), received.miningRules().getFirst().tags());
			ClientPerkFeatures.update(received);
		} finally {
			buf.release();
		}
		var grass = Blocks.GRASS_BLOCK.defaultBlockState();
		assertEquals(0.7, PerkBlockBreaks.clientMultiplier(grass));
		for (var block : List.of(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT, Blocks.STONE)) {
			var state = block.defaultBlockState();
			assertEquals(PerkBlockBreaks.multiplierFor(team, state), PerkBlockBreaks.clientMultiplier(state));
		}
		assertEquals(1.0, PerkBlockBreaks.clientMultiplier(Blocks.STONE.defaultBlockState()));
		team.perksEnabled = false;
		ClientPerkFeatures.update(PerkClientRules.featuresOf(team));
		assertEquals(1.0, PerkBlockBreaks.clientMultiplier(grass));
	}

	@Test
	void 내구도가_있는_네더라이트_장비는_창까지_모두_포함한다() throws IOException {
		var actual = new HashSet<String>();
		try (var reader = new InputStreamReader(getClass().getResourceAsStream(
				"/data/sharedfate/tags/item/netherite_gear.json"), StandardCharsets.UTF_8)) {
			JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("values")
					.forEach(id -> actual.add(id.getAsString()));
		}
		var expected = new HashSet<String>();
		for (var item : BuiltInRegistries.ITEM) {
			String id = BuiltInRegistries.ITEM.getKey(item).toString();
			if (id.startsWith("minecraft:netherite_") && new ItemStack(item).isDamageableItem()) {
				expected.add(id);
			}
		}
		assertTrue(actual.contains("minecraft:netherite_spear"));
		assertEquals(expected, actual);
	}

	@Test
	void 원정_준비물은_프리즘_확률_조건과_증가폭을_알린다() {
		PerkRegistry.loadBundled();
		String text = PerkRegistry.byId("sharedfate:expedition_kit").orElseThrow().description();
		assertTrue(text.contains("프리즘이 나올 수 있으면"));
		assertTrue(text.contains("골드 확률 3%p가 프리즘으로 옮겨갑니다"));
	}

	@Test
	void 엑스레이는_주_손과_표시_상한을_알린다() {
		PerkRegistry.loadBundled();
		String text = PerkRegistry.byId("sharedfate:diamond_sundial").orElseThrow().description();
		assertTrue(text.contains("주 손"));
		assertTrue(text.contains("최대 16개"));
	}
}
