package com.sharedfate.sync;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.sharedfate.TestBootstrap;
import net.minecraft.core.HolderGetter;
import net.minecraft.server.players.SleepStatus;
import net.minecraft.util.RandomSource;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootPool;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GamePaceTest {
	@Test
	void 한_명만_자도_밤을_넘긴다() throws Exception {
		var status = new SleepStatus();
		var active = SleepStatus.class.getDeclaredField("activePlayers");
		var asleep = SleepStatus.class.getDeclaredField("sleepingPlayers");
		active.setAccessible(true);
		asleep.setAccessible(true);
		for (int size = 2; size <= 4; size++) {
			active.setInt(status, size);
			asleep.setInt(status, 0);
			assertFalse(status.areEnoughSleeping(WorldGameRules.SLEEP_PERCENTAGE));
			asleep.setInt(status, 1);
			assertTrue(status.areEnoughSleeping(WorldGameRules.SLEEP_PERCENTAGE));
		}
	}

	@Test
	void 엔더맨은_약탈_없이도_진주를_떨어뜨린다() throws Exception {
		var registries = TestBootstrap.registries();
		var file = Path.of("src/main/resources/data/minecraft/loot_table/entities/enderman.json");
		// 서버의 전리품 등록소 없이도 실제 묶음의 추첨과 약탈 보정을 실행한다.
		var pools = JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonArray("pools");
		assertEquals(1, pools.size());
		var pool = LootPool.CODEC.parse(registries.createSerializationContext(JsonOps.INSTANCE),
				pools.get(0)).getOrThrow();
		var constructor = LootContext.class.getDeclaredConstructor(LootParams.class, RandomSource.class,
				HolderGetter.Provider.class);
		constructor.setAccessible(true);
		var params = new LootParams(null, ContextMap.EMPTY, Map.of(), 0);
		var context = constructor.newInstance(params, RandomSource.create(47), registries);
		for (int kill = 0; kill < 1000; kill++) {
			var drops = new ArrayList<ItemStack>();
			pool.addRandomItems(drops::add, context);
			assertEquals(1, drops.stream().filter(stack -> stack.is(Items.ENDER_PEARL))
					.mapToInt(ItemStack::getCount).sum());
		}
	}
}
