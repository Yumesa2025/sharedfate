package com.sharedfate.perk;

import com.google.gson.JsonParser;
import com.sharedfate.TestBootstrap;
import com.sharedfate.perk.effect.*;
import com.sharedfate.team.TeamState;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.SpectralArrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.entity.ai.attributes.Attributes;
import com.sharedfate.recipe.ShieldRecipes;
import org.junit.jupiter.api.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** 방패의 사람별 상태, 실제 번들 정의, 확률 소모량을 함께 검증한다. */
class ShieldCombatTest {
	@BeforeAll static void bootstrap() { TestBootstrap.ensureInitialized(); }
	@BeforeEach void load() { PerkRegistry.loadBundled(); PerkSetRegistry.loadBundled(); }
	@AfterEach void clear() { PerkShieldCombat.clear(); PerkRegistry.clear(); PerkSetRegistry.clear(); }
	private Perk perk(String id) { return PerkRegistry.byId("sharedfate:" + id).orElseThrow(); }

	@Test void 반격은_막은_사람의_다음_근접_한번만_세초_안에_두배다() {
		UUID first = UUID.randomUUID(), second = UUID.randomUUID();
		PerkShieldCombat.arm(first, 100);
		assertEquals(1, PerkShieldCombat.consume(second, 101, true));
		assertEquals(1, PerkShieldCombat.consume(first, 102, false));
		assertEquals(2, PerkShieldCombat.consume(first, 160, true));
		assertEquals(1, PerkShieldCombat.consume(first, 160, true));
		PerkShieldCombat.arm(first, 200);
		assertEquals(1, PerkShieldCombat.consume(first, 261, true));
	}
	/** 사람이 정한 것(2026-11-11, 인터뷰) — 재사용 6초, 피해는 방어력 숫자 그대로. */
	@Test void 돌진은_개인별_육초_쿨타임이고_방어력만큼_때린다() {
		UUID first = UUID.randomUUID(), second = UUID.randomUUID();
		assertTrue(PerkShieldCombat.startRush(first, 10));
		assertFalse(PerkShieldCombat.startRush(first, 129));
		assertTrue(PerkShieldCombat.startRush(second, 11));
		assertTrue(PerkShieldCombat.startRush(first, 130));
		assertEquals(20, PerkShieldCombat.rushDamage(20));
		assertEquals(3, PerkShieldCombat.rushDamage(3));
		assertEquals(0, PerkShieldCombat.rushDamage(0));
		assertEquals(0, PerkShieldCombat.rushDamage(-4));
	}
	/**
	 * 사람이 정한 것(2026-12-10) — 「창돌진 같은 느낌」, 「창과 똑같이 수평만」. 바닐라 창 돌진 III 과 같은
	 * 세기로 시선의 수평 성분만큼 한 번 민다. 정규화하지 않아 위·아래를 볼수록 약해진다.
	 */
	@Test void 돌진은_바닐라_창_돌진_3과_같은_세기로_수평으로만_민다() {
		assertEquals(0.458 * 3, PerkShieldCombat.RUSH_IMPULSE, 1.0e-9);
		Vec3 level = PerkShieldCombat.rushImpulse(Entity.calculateViewVector(0F, 37F));
		assertNotNull(level);
		// 바닐라 시선 벡터는 float 으로 계산되어 소수 넷째 자리에서 어긋난다.
		assertEquals(PerkShieldCombat.RUSH_IMPULSE, level.length(), 1.0e-3, "정면이면 세기 그대로");
		assertEquals(0, level.y);
		Vec3 up = PerkShieldCombat.rushImpulse(Entity.calculateViewVector(-60F, 37F));
		assertNotNull(up);
		assertEquals(0, up.y, "위를 봐도 뜨지 않는다");
		assertEquals(PerkShieldCombat.RUSH_IMPULSE * 0.5, up.length(), 1.0e-3, "60도 위를 보면 절반");
	}
	/** 밀친 뒤 잠깐은 기다리고, 그 뒤로 달리기보다 느려지거나 1초가 지나면 길 위 타격을 그만둔다. */
	@Test void 돌진은_느려지거나_1초가_지나면_끝난다() {
		assertFalse(PerkShieldCombat.rushOver(1, 0.0), "위치 패킷이 늦은 첫 틱엔 끝내지 않는다");
		assertFalse(PerkShieldCombat.rushOver(PerkShieldCombat.RUSH_MIN_TICKS, 0.0));
		assertTrue(PerkShieldCombat.rushOver(PerkShieldCombat.RUSH_MIN_TICKS + 1, 0.2));
		assertFalse(PerkShieldCombat.rushOver(PerkShieldCombat.RUSH_MIN_TICKS + 1, 0.8));
		assertTrue(PerkShieldCombat.rushOver(PerkShieldCombat.RUSH_MAX_TICKS, 3.0));
	}
	@Test void 바로_위아래를_보면_돌진하지_않고_쿨타임도_걸지_않는다() {
		UUID id = UUID.randomUUID();
		// 실제 시선 계산 그대로 — 고개는 ±90도까지 젖혀진다.
		for (float yaw : new float[]{0F, 37F, -135F, 180F}) {
			assertNull(PerkShieldCombat.rushImpulse(Entity.calculateViewVector(-90F, yaw)));
			assertNull(PerkShieldCombat.rushImpulse(Entity.calculateViewVector(90F, yaw)));
			assertNull(PerkShieldCombat.beginRush(id, 10, Entity.calculateViewVector(-90F, yaw)));
		}
		// 나가지 못한 돌진은 쿨타임을 남기지 않아 곧바로 다시 돌진할 수 있다.
		Vec3 step = PerkShieldCombat.beginRush(id, 11, Entity.calculateViewVector(-60F, 37F));
		assertNotNull(step);
		assertEquals(PerkShieldCombat.RUSH_IMPULSE * 0.5, step.length(), 1.0e-3);
		assertEquals(0, step.y);
		assertNull(PerkShieldCombat.beginRush(id, 12, Entity.calculateViewVector(0F, 0F)));
	}
	@Test void 도끼에_무력화된_방패로는_돌진하지_않는다() {
		ItemCooldowns cooldowns = new ItemCooldowns();
		ItemStack shield = new ItemStack(Items.SHIELD);
		assertTrue(PerkShieldCombat.rushShieldReady(shield, cooldowns));
		assertFalse(PerkShieldCombat.rushShieldReady(new ItemStack(Items.IRON_SWORD), cooldowns));
		// 바닐라 무력화(BlocksAttacks.disable)는 방패 스택에 아이템 쿨타임을 건다. 같은 방패 묶음 전체가 묶인다.
		cooldowns.addCooldown(shield, 100);
		assertFalse(PerkShieldCombat.rushShieldReady(shield, cooldowns));
		assertFalse(PerkShieldCombat.rushShieldReady(ShieldRecipes.diamond(), cooldowns));
	}
	@Test void 화살_내구도_대가는_화살과_분광_화살에만_걸린다() throws Exception {
		assertTrue(PerkShieldCombat.wornByArrow(empty(Arrow.class)));
		assertTrue(PerkShieldCombat.wornByArrow(empty(SpectralArrow.class)));
		assertFalse(PerkShieldCombat.wornByArrow(empty(ThrownTrident.class)));
		assertFalse(PerkShieldCombat.wornByArrow(empty(Zombie.class)));
		assertFalse(PerkShieldCombat.wornByArrow(null));
	}
	@Test void 한번_더의_두번째_타격은_반격을_쓰지도_지우지도_않는다() throws Exception {
		ServerPlayer player = empty(ServerPlayer.class);
		UUID id = UUID.randomUUID();
		var uuid = Entity.class.getDeclaredField("uuid"); uuid.setAccessible(true); uuid.set(player, id);
		var attack = TestBootstrap.registries().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DamageTypes.PLAYER_ATTACK);
		DamageSource source = new DamageSource(attack, player);
		PerkShieldCombat.arm(id, 100);
		assertFalse(PerkShieldCombat.inFollowUp());
		assertTrue(PerkShieldCombat.followUpHit(() -> {
			assertTrue(PerkShieldCombat.inFollowUp());
			assertEquals(1, PerkShieldCombat.counterMultiplier(source));
			return true;
		}));
		assertFalse(PerkShieldCombat.inFollowUp());
		// 장전한 반격은 그대로 남아 사람이 직접 휘두른 다음 한 번에 걸린다.
		assertEquals(2, PerkShieldCombat.consume(id, 110, true));
		// 안에서 예외가 나도 표시는 내려간다.
		assertThrows(IllegalStateException.class, () -> PerkShieldCombat.followUpHit(() -> {
			throw new IllegalStateException();
		}));
		assertFalse(PerkShieldCombat.inFollowUp());
	}
	@Test void 내구도_배율은_실제_최대값을_바꾸지_않고_소모량만_바꾼다() {
		TeamState state = TeamState.fresh(20); state.perksEnabled = true;
		state.ownedPerks.add("sharedfate:shield_maintenance");
		ItemStack shield = new ItemStack(Items.SHIELD);
		int maximum = shield.getMaxDamage();
		RandomSource random = RandomSource.create(1234);
		long total = 0;
		for (int i = 0; i < 100000; i++) total += PerkShieldCombat.durability(state, shield, 1, random);
		assertEquals(1 / 1.5, total / 100000.0, 0.01);
		assertEquals(maximum, shield.getMaxDamage());
		assertEquals(5, PerkShieldCombat.durability(state, new ItemStack(Items.DIAMOND_SWORD), 5, random));
		state.perksEnabled = false;
		assertEquals(5, PerkShieldCombat.durability(state, shield, 5, random));
	}
	@Test void 내구도_감소_대가와_세트_무시확률도_계산된다() {
		assertEquals(2, ShieldDurabilityEffect.loss(1, 0.9, 0, 0.9, 0));
		assertEquals(1, ShieldDurabilityEffect.loss(1, 0.9, 0, 0.9, 0.9));
		assertEquals(0, ShieldDurabilityEffect.loss(10, 1, 0.6, 0.599, 0));
		assertEquals(10, ShieldDurabilityEffect.loss(10, 1, 0.6, 0.6, 0));
		for (String json : new String[]{"{\"multiplier\":0}", "{\"ignore_chance\":1.1}", "{\"multiplier\":-1}"})
			assertNull(ShieldDurabilityEffect.fromJson("test", 0, JsonParser.parseString(json).getAsJsonObject()));
	}
	@Test void 화살_내구도_대가는_방패에만_세배로_합쳐진다() {
		PerkShieldCombat.wearContext(3);
		assertEquals(15, PerkShieldCombat.durability(null, new ItemStack(Items.SHIELD), 5, RandomSource.create(1)));
		assertEquals(5, PerkShieldCombat.durability(null, new ItemStack(Items.IRON_SWORD), 5, RandomSource.create(1)));
		PerkShieldCombat.wearContext(1);
	}
	@Test void 반사와_경직은_보스와_플레이어를_제외한다() throws Exception {
		assertTrue(PerkShieldCombat.ordinaryEnemy(empty(Zombie.class)));
		assertFalse(PerkShieldCombat.ordinaryEnemy(empty(EnderDragon.class)));
		assertFalse(PerkShieldCombat.ordinaryEnemy(empty(WitherBoss.class)));
		assertFalse(PerkShieldCombat.ordinaryEnemy(empty(ServerPlayer.class)));
		assertFalse(PerkShieldCombat.ordinaryEnemy(null));
	}
	@Test void 튕겨내기는_스켈레톤_계열만_되돌린다() throws Exception {
		assertTrue(PerkShieldCombat.skeletonShooter(empty(net.minecraft.world.entity.monster.skeleton.Skeleton.class)));
		assertTrue(PerkShieldCombat.skeletonShooter(empty(net.minecraft.world.entity.monster.skeleton.Stray.class)));
		assertTrue(PerkShieldCombat.skeletonShooter(empty(net.minecraft.world.entity.monster.skeleton.Bogged.class)));
		assertFalse(PerkShieldCombat.skeletonShooter(empty(ServerPlayer.class)));
		assertFalse(PerkShieldCombat.skeletonShooter(empty(Zombie.class)));
	}
	@Test void 여섯_증강과_기존_방패의_새_정의가_읽힌다() {
		assertEquals(116, PerkRegistry.all().size());
		assertInstanceOf(ShieldCounterEffect.class, perk("shield_counter").effects().getFirst());
		assertInstanceOf(ShieldRicochetEffect.class, perk("shield_ricochet").effects().getFirst());
		assertInstanceOf(TurtleShellEffect.class, perk("turtle_shell").effects().getFirst());
		assertInstanceOf(ShieldRushEffect.class, perk("shield_rush").effects().getFirst());
		assertEquals(2, perk("shield_maintenance").effects().size());
		assertEquals(1, perk("steel_shield_workshop").effects().size());
		assertEquals(1, perk("grounded_guard").effects().size());
		assertEquals(25, PerkDamage.fallBlockDurabilityCost(5, false));
		assertTrue(perk("shield_rush").setTypes().contains(PerkSetType.DEFENSE));
		assertTrue(perk("shield_rush").setTypes().contains(PerkSetType.SHIELD));
	}
	@SuppressWarnings("unchecked")
	private static <T extends Entity> T empty(Class<T> type) throws Exception {
		var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); field.setAccessible(true);
		return (T) ((sun.misc.Unsafe) field.get(null)).allocateInstance(type);
	}

	@Test void 돌진은_시작한_방패가_깨지거나_교체되면_끝난다() {
		ItemStack shield = new ItemStack(Items.SHIELD);
		assertTrue(PerkShieldCombat.canContinue(shield, shield, true, false));
		assertFalse(PerkShieldCombat.canContinue(shield, shield.copy(), true, false));
		shield.shrink(1);
		assertFalse(PerkShieldCombat.canContinue(shield, shield, true, false));
	}

	@Test void 돌진은_순간이동과_차원이동에서_멈추고_대각선_모서리를_때리지_않는다() {
		ItemStack shield = new ItemStack(Items.SHIELD);
		assertFalse(PerkShieldCombat.canContinue(shield, shield, true, true));
		assertFalse(PerkShieldCombat.canContinue(shield, shield, false, false));
		AABB body = new AABB(5, 0, 5, 7, 2, 7);
		Vec3 movement = new Vec3(6, 0, 6);
		assertTrue(PerkShieldCombat.crosses(body, movement, new AABB(3, 1, 3, 4, 3, 4)));
		assertFalse(PerkShieldCombat.crosses(body, movement, new AABB(0, 1, 5, 1, 3, 6)));
	}

	@Test void 돌진과_살기_자동타격은_반격을_보존한다() throws Exception {
		ServerPlayer player = empty(ServerPlayer.class);
		UUID id = UUID.randomUUID();
		var uuid = Entity.class.getDeclaredField("uuid");
		uuid.setAccessible(true);
		uuid.set(player, id);
		var attack = TestBootstrap.registries().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DamageTypes.PLAYER_ATTACK);
		DamageSource source = new DamageSource(attack, player);
		PerkShieldCombat.arm(id, 100);
		assertTrue(PerkShieldCombat.automaticHit(() -> PerkShieldCombat.counterMultiplier(source) == 1));
		assertFalse(PerkShieldCombat.inFollowUp());
		assertEquals(2, PerkShieldCombat.consume(id, 101, true));
	}

	@Test void 철벽은_넉백_대가보다_우선하고_폭발도_막는다() {
		TeamState state = TeamState.fresh(20);
		state.perksEnabled = true;
		state.ownedPerks.add("sharedfate:light_step");
		state.ownedPerks.add("sharedfate:deflated_shield");
		assertFalse(PerkShieldCombat.ironWall(state, Attributes.KNOCKBACK_RESISTANCE));
		state.ownedPerks.add("sharedfate:iron_wall");
		assertTrue(PerkShieldCombat.ironWall(state, Attributes.KNOCKBACK_RESISTANCE));
		assertTrue(PerkShieldCombat.ironWall(state, Attributes.EXPLOSION_KNOCKBACK_RESISTANCE));
		assertFalse(PerkShieldCombat.ironWall(state, Attributes.ARMOR));
	}

	@Test void 설명은_일반_저항과_내구도_소모량을_표시한다() {
		assertTrue(perk("deflated_shield").description().contains("일반 공격에 밀리는 힘이 기본 저항 기준으로 20% 커집니다"));
		assertTrue(perk("shield_counter").description().contains("소모량이 평균 약 11%"));
		assertTrue(perk("shield_maintenance").description().contains("소모량이 평균 1/3 감소"));
	}
}
