package com.sharedfate.sync;

import com.sharedfate.TestBootstrap;
import com.sharedfate.perk.DamageWardTracker;
import com.sharedfate.perk.PerkRegistry;
import com.sharedfate.perk.effect.RallyShardEffect;
import com.sharedfate.team.ShareTeam;
import com.sharedfate.team.TeamState;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.animal.golem.SnowGolem;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SwapAuditRegressionTest {
	@BeforeAll
	static void bootstrap() {
		TestBootstrap.ensureInitialized();
	}

	@Test
	void 정거장과_소집은_기준점과_모든_도착자를_보호한다() {
		UUID anchor = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
		assertEquals(Set.of(anchor, a, b), PositionSwapManager.rallyImmunity(anchor, List.of(a, b)));
	}

	@Test
	void 열외로_이동자가_없어도_접속자가_둘이면_보상_주기를_갱신한다() {
		TeamState state = TeamState.fresh(20F);
		state.enablePositionSwap(1);
		state.positionSwapRemainingTicks = 1;
		assertTrue(PositionSwapManager.advanceCycle(state, 2));
		assertEquals(1200, state.positionSwapRemainingTicks);
		state.positionSwapRemainingTicks = 1;
		assertFalse(PositionSwapManager.advanceCycle(state, 1));
	}

	@Test
	void 소집은_도착한_사람이_있어야_팀_대기를_시작한다() {
		ShareTeam team = ShareTeam.create("소집", UUID.randomUUID());
		var effect = new RallyShardEffect(60, 4800);
		try {
			assertFalse(RallyShardManager.completeSummon(null, team, effect, 0));
			assertFalse(RallyShardCooldown.onCooldown(team.teamId()));
			assertTrue(RallyShardManager.completeSummon(null, team, effect, 1));
			assertEquals(4800, RallyShardCooldown.remainingTicks(team.teamId()));
		} finally {
			RallyShardCooldown.forget(team.teamId());
		}
	}

	@Test
	void 같은_효과라도_개인_출처만_제외한다() {
		for (var type : List.of(MobEffects.WEAKNESS, MobEffects.MINING_FATIGUE, MobEffects.SLOWNESS)) {
			class Layer extends MobEffectInstance implements EffectSync.PersonalEffect {
				boolean personal;
				Layer() { super(type, 40); }
				public boolean sharedfate$isPersonal() { return personal; }
				public void sharedfate$setPersonal(boolean value) { personal = value; }
			}
			Layer layer = new Layer();
			layer.sharedfate$setPersonal(true);
			assertTrue(EffectSync.personal(layer));
			assertFalse(EffectSync.personal(new MobEffectInstance(type, 40)));
		}
	}

	@Test
	void 방패벽은_눈_골렘을_제외하고_접근하는_방향만_막는다() {
		assertFalse(ProjectileWardManager.hostileShooter(SnowGolem.class));
		assertTrue(ProjectileWardManager.hostileShooter(Skeleton.class));
		Vec3 from = new Vec3(3, 0, 0);
		assertTrue(ProjectileWardManager.approaching(from, new Vec3(-1, 0, 0), Vec3.ZERO));
		assertFalse(ProjectileWardManager.approaching(from, new Vec3(1, 0, 0), Vec3.ZERO));
		assertFalse(ProjectileWardManager.approaching(from, new Vec3(0, 0, 1), Vec3.ZERO));
	}

	@Test
	void 서버_정지_초기화로_이전_월드의_호위_대기가_사라진다() {
		UUID id = UUID.randomUUID();
		assertTrue(DamageWardTracker.tryConsume(id, 100, 120));
		assertFalse(DamageWardTracker.tryConsume(id, 101, 120));
		DamageWardTracker.reset();
		assertEquals(0, DamageWardTracker.remainingTicks(id, 101, 120));
	}

	@Test
	void 기본_설명에_교대_조건과_적용_시점과_대상을_표시한다() {
		PerkRegistry.loadBundled();
		String rotation = description("rotating_buff");
		assertTrue(rotation.contains("10초") && rotation.contains("1분") && rotation.contains("혼자"));
		assertTrue(description("shifting_home").contains("다음 교환"));
		assertTrue(description("swap_bomb").contains("교환하고 약 반 초 뒤"));
		assertTrue(description("flight_charm").contains("비행이 끝난 뒤 1분"));
		assertTrue(description("in_step").contains("적대 몹"));
	}

	private static String description(String id) {
		return PerkRegistry.byId("sharedfate:" + id).orElseThrow().description();
	}
}
