package com.sharedfate.perk;

import com.sharedfate.ops.OpsMode;
import com.sharedfate.perk.effect.*;
import com.sharedfate.recipe.ShieldRecipes;
import com.sharedfate.team.TeamLookup;
import com.sharedfate.team.TeamState;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.SpectralArrow;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.core.Holder;
import org.jetbrains.annotations.Nullable;
import java.util.*;
import java.util.function.BooleanSupplier;

/** 방패를 실제로 막은 사람과 오른손으로 돌진한 사람의 전투 상태. */
public final class PerkShieldCombat {
	private static final Map<UUID, Long> COUNTERS = new HashMap<>();
	private static final Map<UUID, Long> RUSH_READY = new HashMap<>();
	private static final Map<AbstractArrow, ReturnShot> RETURNS = new WeakHashMap<>();
	private static final Map<Mob, Stun> STUNS = new HashMap<>();
	private static final ThreadLocal<Integer> BLOCK_WEAR = ThreadLocal.withInitial(() -> 1);
	/**
	 * 무기 3단계 「한 번 더」의 두 번째 타격을 넣는 중이면 참.
	 *
	 * <p>두 번째 타격은 첫 타격과 같은 피해원(근접 · 직접)으로 {@code hurtServer} 를 다시 부르므로, 표시가 없으면
	 * {@link #counterMultiplier} 가 그 사이 막아서 장전한 반격을 절반 피해에 써 버린다. 반격은 사람이 직접
	 * 휘두른 다음 한 번에 걸려야 한다.
	 */
	private static final ThreadLocal<Boolean> FOLLOW_UP = ThreadLocal.withInitial(() -> false);
	private record ReturnShot(ServerPlayer player, LivingEntity shooter, double speed) {}
	private record Stun(long until) {}
	private PerkShieldCombat() {}

	public static void register() {
		UseItemCallback.EVENT.register((player, level, hand) -> {
			if (player instanceof ServerPlayer serverPlayer && hand == InteractionHand.MAIN_HAND)
				rush(serverPlayer);
			// 쿨타임 동안에도 평소처럼 방패로 막을 수 있다.
			return InteractionResult.PASS;
		});
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (com.sharedfate.ops.OpsServer.frozen()) return;
			long now = server.getTickCount();
			COUNTERS.values().removeIf(expiry -> expiry < now);
			RUSH_READY.values().removeIf(expiry -> expiry <= now);
			tickDashes(server);
			STUNS.entrySet().removeIf(entry -> {
				if (entry.getKey().isRemoved() || entry.getValue().until() <= now) {
					return true;
				}
				entry.getKey().setDeltaMovement(Vec3.ZERO);
				return false;
			});
			// 0.45.0-dev 로 만든 다이아몬드 방패는 막는 동안 달리지 못하는 옛 값을 들고 있다.
			// 1초에 한 번 접속한 사람의 가방을 훑어 고친다. 고친 칸은 바닐라 슬롯 동기화가 다음
			// 틱에 클라이언트로 보내고, 들고 막는 중이어도 LocalPlayer 가 새 물건으로 갈아 쥔다.
			if (now % LEGACY_SHIELD_SCAN_TICKS == 0) {
				for (ServerPlayer player : OpsMode.participants(server.getPlayerList().getPlayers())) {
					fixLegacyDiamondShields(player);
				}
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> clear());
	}

	/** 옛 다이아몬드 방패를 찾아 고치는 주기(틱). 가방 한 번 훑기는 가벼워 1초면 넉넉하다. */
	private static final int LEGACY_SHIELD_SCAN_TICKS = 20;

	/**
	 * 이 사람 가방(손·갑옷·왼손 칸 포함)의 방패를 손본다 — 옛 다이아몬드 방패를 고치고, 세트 「방패
	 * 4단계」({@link ShieldFreeMovementEffect})에 맞춰 막는 동안 달릴 수 있는 쓰기 효과를 붙였다 뗀다.
	 * 막는 중에 바꿔도 바닐라가 다음 틱에 손에 든 새 물건으로 갈아 쥔다.
	 */
	static void fixLegacyDiamondShields(ServerPlayer player) {
		boolean free = has(player, ShieldFreeMovementEffect.class);
		var inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (stack.isEmpty()) {
				continue;
			}
			boolean changed = ShieldRecipes.fixLegacyDiamond(stack);
			changed |= ShieldRecipes.applyFreeMovement(stack, free);
			if (changed) {
				inventory.setChanged();
			}
		}
	}

	public static List<PerkEffect> effects(TeamState state) {
		if (state == null || !state.perksEnabled) return List.of();
		List<PerkEffect> result = new ArrayList<>();
		for (String id : state.ownedPerks) PerkRegistry.byId(id).ifPresent(p -> result.addAll(p.effects()));
		result.addAll(PerkSetEffects.activeEffectsOf(state));
		return result;
	}
	public static boolean has(ServerPlayer player, Class<? extends PerkEffect> type) {
		return effects(TeamLookup.stateOf(player.getUUID())).stream().anyMatch(type::isInstance);
	}
	public static boolean turtle(Entity entity) {
		return entity instanceof ServerPlayer player && player.getUseItem().is(Items.SHIELD)
				&& has(player, TurtleShellEffect.class);
	}
	public static boolean ordinaryEnemy(Entity entity) {
		return entity instanceof Mob && entity instanceof Enemy
				&& !(entity instanceof EnderDragon) && !(entity instanceof WitherBoss);
	}
	static boolean skeletonShooter(Entity entity) { return entity instanceof AbstractSkeleton; }
	public static int blockWearMultiplier(Entity entity, DamageSource source) {
		return entity instanceof ServerPlayer player && wornByArrow(source.getDirectEntity())
				&& has(player, ShieldRicochetEffect.class) ? 3 : 1;
	}
	/**
	 * 「튕겨내기」 대가(내구도 ×3)가 걸리는 투사체인가. 설명이 「화살」이므로 화살 · 분광 화살만이다.
	 * {@code AbstractArrow} 로 보면 삼지창까지 걸린다.
	 */
	static boolean wornByArrow(@Nullable Entity direct) {
		return direct instanceof Arrow || direct instanceof SpectralArrow;
	}
	public static int wearContext() { return BLOCK_WEAR.get(); }
	public static void wearContext(int multiplier) { BLOCK_WEAR.set(multiplier); }

	/** 바닐라가 실제로 막아 낸 양만 받는다. 방향·관통·지연 판정은 바닐라 몫이다. */
	public static void onBlocked(Entity entity, DamageSource source, float blocked) {
		if (!(entity instanceof ServerPlayer player) || !(blocked > 0)) return;
		if (has(player, ShieldCounterEffect.class)) arm(player.getUUID(), player.level().getServer().getTickCount());
		if (has(player, ShieldRicochetEffect.class)
				&& source.getDirectEntity() instanceof AbstractArrow arrow
				&& source.getEntity() instanceof LivingEntity shooter && skeletonShooter(shooter)) {
			RETURNS.put(arrow, new ReturnShot(player, shooter, Math.max(1, arrow.getDeltaMovement().length())));
		}
		if (has(player, TurtleShellEffect.class) && ordinaryEnemy(source.getEntity())) {
			Entity attacker = source.getEntity();
			if (attacker.hurtServer(player.level(), player.damageSources().thorns(player), blocked * 0.5F))
				PerkProcFeedback.fire(player, "sharedfate:turtle_shell");
		}
	}

	/** 화살의 바닐라 반동 직전에 실행하여 감속·소멸로 덮어쓰이지 않게 한다. */
	public static boolean returnArrow(AbstractArrow arrow) {
		ReturnShot shot = RETURNS.remove(arrow);
		if (shot == null || !shot.shooter().isAlive()) return false;
		Vec3 direction = shot.shooter().getEyePosition().subtract(shot.player().getEyePosition()).normalize();
		arrow.setOwner(shot.player());
		arrow.setPos(shot.player().getEyePosition().add(direction.scale(0.8)));
		arrow.shoot(direction.x, direction.y, direction.z, (float) shot.speed(), 0);
		arrow.needsSync = true;
		arrow.syncVelocity = true;
		PerkProcFeedback.fire(shot.player(), "sharedfate:shield_ricochet");
		return true;
	}

	static void arm(UUID player, long now) { COUNTERS.put(player, now + 60); }
	static double consume(UUID player, long now, boolean melee) {
		if (!melee) return 1;
		Long expiry = COUNTERS.remove(player);
		return expiry != null && now <= expiry ? 2 : 1;
	}
	public static double counterMultiplier(DamageSource source) {
		// 「한 번 더」의 두 번째 타격은 반격을 쓰지도 지우지도 않는다(FOLLOW_UP 머리말).
		if (FOLLOW_UP.get()) return 1;
		if (source == null || !(source.getEntity() instanceof ServerPlayer player)) return 1;
		if (!has(player, ShieldCounterEffect.class)) { COUNTERS.remove(player.getUUID()); return 1; }
		double multiplier = consume(player.getUUID(), player.level().getServer().getTickCount(),
				source.is(DamageTypes.PLAYER_ATTACK) && source.getDirectEntity() == player);
		if (multiplier > 1) PerkProcFeedback.fire(player, "sharedfate:shield_counter");
		return multiplier;
	}

	/** 「한 번 더」의 두 번째 타격을 넣는다. 그동안은 반격을 소모하지 않는다. */
	public static boolean followUpHit(BooleanSupplier hit) {
		return automaticHit(hit);
	}

	/** 추가타·돌진·살기는 플레이어 귀속을 유지하면서 반격을 보존한다. */
	public static boolean automaticHit(BooleanSupplier hit) {
		boolean previous = FOLLOW_UP.get();
		FOLLOW_UP.set(true);
		try { return hit.getAsBoolean(); }
		finally { FOLLOW_UP.set(previous); }
	}
	static boolean inFollowUp() { return FOLLOW_UP.get(); }

	/** 내구성 마법과 기존 장비 배율을 지난 뒤 방패에만 적용한다. */
	public static int durability(TeamState state, ItemStack stack, int amount, net.minecraft.util.RandomSource random) {
		if (amount <= 0 || !stack.is(Items.SHIELD)) return amount;
		int loss = (int) Math.min(Integer.MAX_VALUE, (long) amount * wearContext());
		for (PerkEffect effect : effects(state)) {
			if (effect instanceof ShieldDurabilityEffect shield)
				loss = ShieldDurabilityEffect.loss(loss, shield.multiplier(), shield.ignoreChance(),
						random.nextDouble(), random.nextDouble());
		}
		return loss;
	}

	// ------------------------------------------------------------------ 방패 돌진
	//
	// 사람이 정한 것(2026-12-10) — 「창돌진 같은 느낌으로 날라가게」, 모양은 「창과 똑같이 수평만」.
	// 0.45.14-dev 까지는 서버가 틱마다 수평 속도를 덮어써 10칸을 미끄러지고(공중에서도 안 떨어짐) 정확히
	// 10칸에서 멈췄다. 이제는 바닐라 창의 「돌진(Lunge)」 마법(data/minecraft/enchantment/lunge.json ·
	// ApplyEntityImpulse)과 같은 방식으로 <b>출발할 때 한 번만</b> 민다.
	//   - 시선 벡터에 (1, 0, 1) 을 곱해 세로를 지우고 세기를 곱한다. 정규화하지 않는다 — 위·아래를 볼수록
	//     약해지는 것까지 창과 같다.
	//   - 지금 속도에 <b>더한다</b>(addDeltaMovement). 달리거나 점프 중에 쓰면 더 멀리 간다.
	//   - 그 뒤는 바닐라 중력 · 마찰에 맡긴다. 땅에서는 마찰이 커서 몇 칸, 공중에서는 훨씬 멀리 간다.
	//   - 밀친 직후 10틱 낙하 피해 유예(applyPostImpulseGraceTime(10))와 창 돌진 소리도 바닐라와 같다.
	// 길 위의 적은 관통하며 한 번씩 방어력만큼 때리고, 일반 몹은 5초 경직, 맞힌 적마다 방패 내구도 10, 재사용 6초.

	/** 재사용 대기(틱). 6초. */
	static final int RUSH_COOLDOWN_TICKS = 120;
	/** 미는 세기. 바닐라 창 돌진 III(0.458 × 3)과 같다. */
	static final double RUSH_IMPULSE = 1.374D;
	/** 한 틱에 이보다 적게 움직이면 돌진이 끝난 것으로 본다. 달리기(틱당 약 0.28칸)보다 조금 빠르다. */
	static final double RUSH_END_STEP = 0.35D;
	/** 밀친 뒤 이 틱까지는 느려져도 끝내지 않는다. 위치 패킷이 한 틱 늦게 오는 흔들림을 넘긴다. */
	static final int RUSH_MIN_TICKS = 3;
	/** 어떻게 움직이든 이 틱이 지나면 길 위 타격을 그만둔다. 1초. */
	static final int RUSH_MAX_TICKS = 20;
	/** 밀친 직후 낙하 피해를 봐주는 틱. 바닐라 ApplyEntityImpulse 와 같은 값. */
	static final int RUSH_FALL_GRACE_TICKS = 10;
	/** 일반 몹 경직(틱). 5초. */
	static final int RUSH_STUN_TICKS = 100;
	/** 맞힌 적 하나마다 닳는 방패 내구도. */
	static final int RUSH_WEAR = 10;

	/** 지금 나가는 중인 돌진. 사람마다 하나. */
	private static final class Dash {
		final Set<UUID> hit = new HashSet<>();
		final ServerLevel level;
		final ItemStack shield;
		boolean teleported;
		Vec3 last;
		int ticks;
		Dash(ServerPlayer player) {
			level = player.level();
			shield = player.getMainHandItem();
			last = player.position();
		}
		boolean valid(ServerPlayer player) {
			return canContinue(shield, player.getMainHandItem(), level == player.level(), teleported);
		}
	}
	private static final Map<UUID, Dash> DASHES = new HashMap<>();

	/** 타격 도중에도 순간이동할 수 있어 순회 중인 표는 직접 바꾸지 않는다. */
	public static void onTeleport(UUID id) {
		Dash dash = DASHES.get(id);
		if (dash != null) dash.teleported = true;
	}

	static boolean canContinue(ItemStack start, ItemStack held, boolean sameLevel, boolean teleported) {
		return sameLevel && !teleported && start == held && held.is(Items.SHIELD);
	}

	/** 철벽은 두 종류의 넉백 모두 다른 저항 보정을 마친 뒤 막는다. */
	public static boolean ironWall(TeamState state, Holder<Attribute> attribute) {
		return (attribute == Attributes.KNOCKBACK_RESISTANCE || attribute == Attributes.EXPLOSION_KNOCKBACK_RESISTANCE)
				&& state != null && state.perksEnabled && state.ownedPerks.contains("sharedfate:iron_wall");
	}

	public static int rushRemaining(ServerPlayer player) {
		return (int) Math.max(0, RUSH_READY.getOrDefault(player.getUUID(), 0L) - player.level().getServer().getTickCount());
	}
	static boolean startRush(UUID player, long now) {
		if (RUSH_READY.getOrDefault(player, 0L) > now) return false;
		RUSH_READY.put(player, now + RUSH_COOLDOWN_TICKS);
		return true;
	}
	/** 사람이 정한 것(2026-11-11) — 방어력의 절반이 아니라 방어력 숫자 그대로(다이아 전신 20). */
	static float rushDamage(int armor) { return Math.max(0, armor); }
	/**
	 * 한 번 밀 속도. 바닐라 창 돌진처럼 시선에서 세로만 지우고 세기를 곱한다(정규화하지 않는다).
	 * 바로 위·아래를 보면 수평 성분이 없어 null 이다.
	 */
	static @Nullable Vec3 rushImpulse(Vec3 look) {
		Vec3 flat = new Vec3(look.x, 0, look.z);
		return flat.lengthSqr() < 1.0e-12 ? null : flat.scale(RUSH_IMPULSE);
	}
	/**
	 * 미는 속도를 먼저 정하고, 나갈 수 있을 때만 쿨타임을 건다. 나가지도 않는 돌진에 쿨타임을 묶지 않는다.
	 * 쿨타임 중이거나 방향이 없으면 null.
	 */
	static @Nullable Vec3 beginRush(UUID player, long now, Vec3 look) {
		Vec3 impulse = rushImpulse(look);
		return impulse != null && startRush(player, now) ? impulse : null;
	}
	/** 돌진이 끝났는가. 밀친 뒤 잠깐은 기다리고, 그 뒤로는 달리기보다 느려지면 끝이다. */
	static boolean rushOver(int ticks, double step) {
		return ticks >= RUSH_MAX_TICKS || (ticks > RUSH_MIN_TICKS && step < RUSH_END_STEP);
	}
	/**
	 * 돌진에 쓸 수 있는 방패인가. 도끼에 맞아 무력화된 방패는 아이템 쿨타임이 걸려 있고, 그동안은 막지 못하니
	 * 돌진도 하지 않는다. 바닐라의 쿨타임 검사는 Fabric 의 {@code UseItemCallback} 보다 뒤에 있어 여기서 본다.
	 */
	static boolean rushShieldReady(ItemStack shield, ItemCooldowns cooldowns) {
		return shield.is(Items.SHIELD) && !cooldowns.isOnCooldown(shield);
	}
	private static void rush(ServerPlayer player) {
		ItemStack shield = player.getMainHandItem();
		if (!rushShieldReady(shield, player.getCooldowns()) || player.isSpectator() || !player.isAlive()
				|| player.isPassenger() || DASHES.containsKey(player.getUUID())
				|| !has(player, ShieldRushEffect.class) || rushRemaining(player) > 0) return;
		Vec3 impulse = beginRush(player.getUUID(), player.level().getServer().getTickCount(), player.getLookAngle());
		if (impulse == null) return;
		DASHES.put(player.getUUID(), new Dash(player));
		lunge(player, impulse);
	}
	/**
	 * 바닐라 창 돌진(ApplyEntityImpulse)과 같은 순서로 한 번 민다 — 지금 속도에 더하고, 본인에게 속도를
	 * 보내고, 낙하 피해 유예를 걸고, 돌진 소리를 낸다.
	 *
	 * <p>사람의 자리는 클라이언트가 정하므로 속도를 <b>본인에게</b> 보내야 실제로 움직인다. 26.3 에서 그 깃발은
	 * {@code syncVelocity} 다({@code ServerEntity} 가 본인과 지켜보는 사람 모두에게 보낸다). {@code needsSync} 는
	 * 지켜보는 사람에게만 가서 본인은 그대로다. 최후의 저항 넉백과 같은 방식이다.
	 */
	private static void lunge(ServerPlayer player, Vec3 impulse) {
		player.addDeltaMovement(impulse);
		player.syncVelocity = true;
		player.applyPostImpulseGraceTime(RUSH_FALL_GRACE_TICKS);
		var sound = switch (player.getRandom().nextInt(3)) {
			case 0 -> net.minecraft.sounds.SoundEvents.LUNGE_1;
			case 1 -> net.minecraft.sounds.SoundEvents.LUNGE_2;
			default -> net.minecraft.sounds.SoundEvents.LUNGE_3;
		};
		player.level().playSound(null, player.getX(), player.getY(), player.getZ(), sound,
				net.minecraft.sounds.SoundSource.PLAYERS, 1.0F, 1.0F);
	}
	/** 틱마다 돌진을 지켜본다 — 지나온 길의 적을 때리고, 느려지면 끝낸다. 다시 밀지는 않는다. */
	private static void tickDashes(net.minecraft.server.MinecraftServer server) {
		if (DASHES.isEmpty()) return;
		Iterator<Map.Entry<UUID, Dash>> it = DASHES.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<UUID, Dash> entry = it.next();
			ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
			Dash dash = entry.getValue();
			if (player == null || !player.isAlive() || player.isRemoved() || player.isSpectator() || !dash.valid(player)) {
				it.remove();
				continue;
			}
			dash.ticks++;
			Vec3 now = player.position();
			hitAlong(player, dash, now);
			double step = Math.hypot(now.x - dash.last.x, now.z - dash.last.z);
			dash.last = now;
			if (rushOver(dash.ticks, step) || !dash.valid(player)) it.remove();
		}
	}
	/** 적 상자를 돌진자의 반폭만큼 늘려 몸 중심의 이동 선분과 교차하는지 본다. */
	static boolean crosses(AABB body, Vec3 movement, AABB target) {
		AABB expanded = target.inflate(body.getXsize() / 2, body.getYsize() / 2, body.getZsize() / 2);
		Vec3 end = body.getCenter(), start = end.subtract(movement);
		return expanded.contains(start) || expanded.contains(end) || expanded.clip(start, end).isPresent();
	}

	/** 지난 틱 자리에서 지금 자리까지 몸이 쓸고 간 상자 안의 적을 한 번씩 때린다. 빨라도 건너뛰지 않는다. */
	private static void hitAlong(ServerPlayer player, Dash dash, Vec3 now) {
		ServerLevel level = player.level();
		AABB body = player.getBoundingBox().inflate(0.5D);
		Vec3 movement = now.subtract(dash.last);
		AABB swept = body.expandTowards(dash.last.subtract(now));
		for (Entity target : level.getEntities(player, swept)) {
			if (!dash.valid(player)) return;
			if (!crosses(body, movement, target.getBoundingBox())) continue;
			Entity victim = target instanceof EnderDragonPart part ? part.parentMob : target;
			if (!(victim instanceof Mob) || !(victim instanceof Enemy) || !dash.hit.add(victim.getUUID())) continue;
			float damage = rushDamage(player.getArmorValue());
			boolean hurt = automaticHit(() -> victim instanceof EnderDragon dragon
					? dragon.hurt(level, target instanceof EnderDragonPart part ? part : dragon.head,
							player.damageSources().playerAttack(player), damage)
					: victim.hurtServer(level, player.damageSources().playerAttack(player), damage));
			if (!hurt) continue;
			PerkProcFeedback.fire(player, "sharedfate:shield_rush");
			dash.shield.hurtAndBreak(RUSH_WEAR, player, InteractionHand.MAIN_HAND);
			if (ordinaryEnemy(victim)) {
				Mob mob = (Mob) victim;
				STUNS.put(mob, new Stun(level.getServer().getTickCount() + RUSH_STUN_TICKS));
				mob.setDeltaMovement(Vec3.ZERO);
			}
			if (!dash.valid(player)) return;
		}
	}
	/** 저장되는 NoAI 값을 건드리지 않아 경직 중 청크를 떠나도 영구 정지하지 않는다. */
	public static boolean stunned(Mob mob) {
		Stun stun = STUNS.get(mob);
		return stun != null && mob.level().getServer() != null
				&& stun.until() > mob.level().getServer().getTickCount();
	}
	static void clear() {
		STUNS.clear(); COUNTERS.clear(); RUSH_READY.clear(); DASHES.clear(); RETURNS.clear(); BLOCK_WEAR.remove(); FOLLOW_UP.remove();
	}
}
