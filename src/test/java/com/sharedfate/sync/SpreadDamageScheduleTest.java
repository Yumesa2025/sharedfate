package com.sharedfate.sync;

import com.sharedfate.TestBootstrap;
import com.sharedfate.sync.SpreadDamageManager.Gate;
import com.sharedfate.sync.SpreadDamageManager.Spread;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SpreadDamageScheduleTest {
	@Test void 일곱번째_몫_뒤에_맞아도_각자_피해원과_여덟번의_일정을_지킨다() {
		TestBootstrap.ensureInitialized();
		var types = TestBootstrap.registries().lookupOrThrow(Registries.DAMAGE_TYPE);
		var melee = new DamageSource(types.getOrThrow(DamageTypes.MOB_ATTACK));
		var fall = new DamageSource(types.getOrThrow(DamageTypes.FALL));
		UUID first = UUID.randomUUID(), second = UUID.randomUUID();
		Spread spread = new Spread();
		spread.add(first, melee, new Gate(8, 8, 20), 8);
		int count = 0;
		for (int tick = 1; tick <= 319; tick++) {
			if (tick == 160) spread.add(second, fall, new Gate(16, 16, 20), 8);
			for (var hit : List.copyOf(spread.hits)) {
				if (!hit.due()) continue;
				if (count < 8) {
					assertEquals(20 * (count + 1), tick);
					assertEquals(first, hit.victimId);
					assertSame(melee, hit.source);
					assertEquals(1, spread.takeSlice(hit));
				} else {
					assertEquals(159 + 20 * (count - 7), tick);
					assertEquals(second, hit.victimId);
					assertSame(fall, hit.source);
					assertEquals(2, spread.takeSlice(hit));
				}
				count++;
			}
			if (tick == 160) assertEquals(16, spread.remaining());
		}
		assertEquals(16, count);
		assertFalse(spread.pending());
	}

	@Test void 탈퇴한_피격자는_온라인이어도_현재_팀원으로_대체한다() {
		UUID former = UUID.randomUUID(), current = UUID.randomUUID();
		assertEquals(current, SpreadDamageManager.pickMember(List.of(current), former, id -> id));
		assertNull(SpreadDamageManager.pickMember(List.of(current), former, id -> null));
	}
}
