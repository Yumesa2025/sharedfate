package com.sharedfate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sharedfate.perk.PerkTriggers;
import com.sharedfate.perk.PerkChoiceSession;
import com.sharedfate.perk.PerkDamage;
import com.sharedfate.sync.DifficultyEscalation;
import com.sharedfate.sync.GameStartManager;
import com.sharedfate.sync.SharedAreaDamage;
import com.sharedfate.sync.SharedEffectDamage;
import com.sharedfate.sync.SpreadDamageManager;
import com.sharedfate.sync.SpreadSliceAccess;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 서버측 피해 진입점에 걸린 SharedFate 의 처리들.
 *
 * <p>하나는 증강의 피해 배율을 실제 피해량에 꽂아 넣는 것이고, 다른 하나는 공유된
 * 상태이상이 팀 전원에게 똑같이 주는 중복 피해를 버리는 것이다. 둘 다 같은
 * {@code hurtServer} 진입점을 보므로 한 mixin 에 모아 둔다.
 *
 * <p>여기에 「완충」({@code spread_damage})의 지점들이 함께 붙어 있다. 피해를 미뤄 두는 곳은
 * 방패 판정({@code applyItemBlocking}) 바로 뒤이고, 나뉜 몫이 방패를 건너뛰는 곳은
 * {@code applyItemBlocking} 진입점이다. 자세한 까닭은 {@link SpreadDamageManager} 머리말에 있다.
 * 나뉘어 들어오는 동안 자연 회복을 막는 대가는 여기 없다 — 예전에는 {@code heal} 진입점에서 모든
 * 회복을 막았지만, 대가가 「자연 회복만」으로 좁혀진 뒤로는(2026-10-16) {@code no_natural_regen}
 * 과 같은 {@link FoodDataNaturalRegenMixin} 이 막는다.
 *
 * <p>이 믹스인이 무는 것은 {@code LivingEntity.hurtServer(ServerLevel, DamageSource, float)}
 * <b>본문</b>이다. 「서버측 피해 진입점이 그 하나」라는 뜻이 <b>아니다</b> — 바닐라 공통 jar 에만
 * {@code hurtServer} 를 선언하는 클래스가 쉰 곳이 넘는다. 다만 {@code LivingEntity} 를 물려받은
 * 것들의 재정의는 <b>둘만 빼고 전부</b> 끝에서 {@code super.hurtServer} 를 부르므로 결국 이
 * 본문으로 돌아오고, 그래서 여기 한 곳만 잡으면 피해당 한 번만 배율이 걸린다. 플레이어가 그
 * 전형이다 — {@code ServerPlayer.hurtServer} → {@code Player.hurtServer} →
 * {@code LivingEntity.hurtServer} 로 곧장 이어진다({@code Avatar} 는 {@code hurtServer} 를
 * 재정의하지 않는다).
 *
 * <p>super 를 부르지 않는 그 둘이 {@code ArmorStand} 와 {@code EnderDragon} 이다. 갑옷 거치대는
 * 증강이 걸릴 일이 없어 상관없지만, <b>드래곤은 회차를 끝내는 상대라 그냥 넘길 수 없다.</b>
 *
 * <h2>엔더 드래곤은 오는 길이 다르다</h2>
 * <p><b>걸리기는 걸린다. 다만 길이 다르고 단서가 셋 붙는다.</b> 「드래곤에게도 평범하게
 * 걸리겠거니」 하고 그 위에 설계하면 어긋난다.
 *
 * <p>{@code EnderDragon.hurtServer} 는 {@code super} 를 부르지 않는다 — 바이트코드에
 * {@code invokespecial} 이 하나도 없고, 받은 것을 그대로
 * {@code hurt(ServerLevel, EnderDragonPart, DamageSource, float)} 로 넘길 뿐이다. 그런데도 이
 * 본문에 닿는 것은 그 뒤가 이렇게 이어지기 때문이다.
 *
 * <pre>{@code
 * EnderDragonPart.hurtServer        // EnderDragonPart 는 Entity 라 이 믹스인이 닿지 않는다
 *   → EnderDragon.hurt(level, part, source, amount)
 *   → EnderDragon.reallyHurt
 *   → invokespecial Mob.hurtServer  // Mob 은 hurtServer 를 선언하지 않는다
 *   → LivingEntity.hurtServer       // ← 여기서 이 믹스인이 발화한다
 * }</pre>
 *
 * <ol>
 *   <li><b>플레이어가 때린 것만 온다.</b> {@code reallyHurt} 는 {@code source.getEntity()} 가
 *       {@code Player} 이거나 피해원이 {@code ALWAYS_HURTS_ENDER_DRAGONS} 일 때만 불린다. 몹이나
 *       환경이 드래곤에게 준 피해는 이 본문에 <b>아예 닿지 않는다.</b> 「드래곤이 <i>받는</i>
 *       피해」를 이 자리에서 만지는 것은 무엇이든 플레이어가 낸 피해에만 듣는다는 뜻이다.
 *       (드래곤이 <i>주는</i> 피해는 얘기가 다르다. 그때 맞는 쪽은 플레이어이므로 평범하게
 *       {@code ServerPlayer.hurtServer} 사슬을 타고 내려오고, {@code mob_damage} 가 걸릴 길도
 *       막혀 있지 않다. 증강 쪽에서 드래곤을 {@code excludes} 로 빼 두었는지는 별개 문제다.)</li>
 *   <li><b>이미 깎인 값이 온다.</b> {@code EnderDragon.hurt} 가 먼저
 *       {@code phase.onHurt(source, amount)} 로 깎고, 머리·목이 아닌 부위였으면
 *       {@code amount / 4 + min(amount, 1)} 로 한 번 더 깎는다. 팀원의 {@code damage_dealt} 는
 *       <b>그렇게 깎이고 남은 값</b>에 곱해진다.</li>
 *   <li><b>아예 안 오는 경우가 있다.</b> 단계가 {@code DYING} 이거나 깎은 값이 {@code 0.01}
 *       미만이면 {@code hurt} 가 먼저 빠져나간다.</li>
 * </ol>
 *
 * <p>취소도 반만 듣는다. HEAD 에서 {@code false} 를 돌려주면 피해는 막히지만
 * {@code EnderDragon.reallyHurt} 가 그 반환값을 {@code pop} 으로 버리기 때문에, 드래곤 쪽
 * 뒷정리(앉은 자세 피해 누적, {@code TAKEOFF} 전환)는 그대로 돈다.
 *
 * <p>근거는 공통 jar 을 {@code javap -p -c} 로 읽은 것이다. <b>26.2 와 26.3 이 완전히 같다</b> —
 * 판올림 회귀가 아니라 처음부터 이 모양이었으므로, 판 번호로 외울 것이 아니라 모양으로 외워야
 * 한다.
 *
 * <p>몹이 주는 피해를 깎는 {@code mob_damage} 증강도 여기를 지난다. 가해자를 보는 자리가
 * 이미 있으므로 별도의 mixin 을 두지 않고 {@link PerkDamage} 안에서 팀원의
 * {@code damage_dealt} 와 나란히 처리한다. 자세한 내용은
 * {@link com.sharedfate.perk.MobPerkModifiers} 참고.
 *
 * <p>피해가 아닌 것이 하나 섞여 있다. 「몽둥이찜질」({@code weapon_knockback})의 넉백을 갈아
 * 끼우는 {@link #sharedfate$applyPerkWeaponKnockback} 다. 근접 공격의 추가 넉백이 정해지는
 * {@code LivingEntity.getKnockback} 이 마침 이 mixin 이 이미 잡고 있는 클래스에 있어,
 * 새 mixin 을 만들고 등록하는 대신 여기에 붙였다.
 *
 * <p>HEAD 에서 인자를 갈아 끼우므로 방패({@code applyItemBlocking})·방어구·흡수·피격 쿨타임
 * 비교({@code lastHurt})가 모두 배율이 반영된 값을 본다. 공유 체력을 맞추는
 * {@code StatMirror} 는 다음 틱에 체력 변화량을 관측하는 방식이라, 이미 배율이 반영되고 난
 * 결과만 본다. 즉 배율이 두 번 곱해질 여지가 없다.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityPerkDamageMixin implements SpreadSliceAccess {

	/**
	 * 직전에 받은 피해량. 피격 쿨타임 안에 들어온 공격이 <b>실제로 얼마나 아픈지</b>를 재는 데
	 * 쓴다.
	 *
	 * <p>{@code hurtServer} 는 {@code LivingEntity.damageCooldownTime > 10} 이고
	 * {@code BYPASSES_COOLDOWN} 이 아니면 <b>{@code amount - lastHurt} 만</b> 실제 피해로 치고,
	 * 그 값이 0 이하이면 통째로 버린다(바이트코드 206~216행). 「호위」가 그 버려질 한 대를
	 * 막았다고 치고 쿨타임을 쓰면 정작 아픈 대를 못 막는다.
	 */
	@Shadow
	protected float lastHurt;

	/**
	 * 남은 피격 쿨타임(틱). <b>26.3 에서 새로 생긴 칸이고, {@code hurtServer} 가 보는 것은
	 * 이쪽이다.</b>
	 *
	 * <p>26.2 까지는 {@code Entity.invulnerableTime} 하나가 이 판정을 맡았다. 26.3 이 그것을
	 * 둘로 쪼갰다 — {@code LivingEntity.damageCooldownTime} 이 {@code public int} 로 새로 생겨
	 * {@code hurtServer} 가 읽고({@code >10}) 쓰고({@code =20}), {@code Entity.invulnerableTime}
	 * 은 {@code private} 이 되면서 <b>피해와 상관이 없어졌다</b>. 그쪽은 이제
	 * {@code Entity.commonTick} 에서 줄어들고 NBT 로 오가며 {@code isTemporarilyInvulnerable()}
	 * 이 읽을 뿐이다. 26.3 {@code LivingEntity} 클래스 파일에는 {@code invulnerableTime} 이라는
	 * 이름이 <b>한 번도 나오지 않는다.</b>
	 *
	 * <p>두 판의 {@code hurtServer} 가 <b>같은 오프셋에서 서로 다른 칸</b>을 만지기 때문에 이
	 * 갈림은 눈에 잘 띄지 않는다.
	 *
	 * <pre>
	 * 26.2  185: getfield invulnerableTime      248: putfield invulnerableTime
	 * 26.3  185: getfield damageCooldownTime    248: putfield damageCooldownTime
	 * </pre>
	 *
	 * <p>실제로 0.27.0-dev 로 26.3 에 올릴 때 {@code Entity.invulnerableTime} 이
	 * {@code private} 이 되어 컴파일이 깨졌고, 접근자 {@code getInvulnerableTime()} 으로 바꾸는
	 * 것으로 끝냈다. <b>컴파일은 통과했고 판정만 조용히 죽었다.</b> 같은 실수가 다시 들어오지
	 * 못하게 {@code SpreadDamageTargetTest} 가 두 칸을 나란히 붙들고 있다.
	 *
	 * <p>{@code @Shadow} 는 접근 제어자까지 대상과 맞아야 하므로 {@code public} 이다.
	 */
	@Shadow
	public int damageCooldownTime;

	/**
	 * 「완충」이 미뤄 둔 몫을 넣을 때 {@link #lastHurt} 를 읽는 통로. {@link SpreadSliceAccess} 참고.
	 *
	 * <p>{@code lastHurt} 를 이미 {@code @Shadow} 로 끌어오고 있는 믹스인이 여기라, 접근자 믹스인을
	 * 새로 만들어 등록하는 대신 이 클래스에 얹었다.
	 */
	@Override
	public float sharedfate$lastHurt() {
		return this.lastHurt;
	}

	/** 「완충」이 미뤄 둔 몫을 넣는 동안만 {@link #lastHurt} 를 0 으로 두었다가 되돌린다. */
	@Override
	public void sharedfate$setLastHurt(float value) {
		this.lastHurt = value;
	}

	/**
	 * 버려야 할 피해를 여기서 전부 걸러낸다.
	 *
	 * <p>두 가지를 본다.
	 *
	 * <ol>
	 *   <li><b>강제 증강 선택 중의 무적</b> — 시간이 멈춰 있어도 용암·낙하·불·익사는 플레이어 자기
	 *       틱에서 계산돼 그대로 들어온다. 선택창이 떠 있는 동안에는 팀원의 피해를 통째로 버린다.
	 *       무적은 {@link com.sharedfate.perk.PerkChoiceSession} 이 시간을 녹이는 순간 함께 풀린다.
	 *       세션이 없으면 첫 줄에서 곧바로 빠져나가므로 평소 피해 처리에는 비용이 없다.</li>
	 *   <li><b>회차 시작 전의 무적</b> — 리더가 「게임 시작」을 누르기 전에는 팀원의 피해를 통째로
	 *       버린다. 체력이 공유라 한 명만 죽어도 팀이 전멸하는데, 아직 시작도 안 한 회차 때문에
	 *       월드가 지워지는 일도 하드코어에서 관전자로 갇히는 일도 없어야 한다. 자세한 까닭은
	 *       {@link com.sharedfate.sync.GameStartManager#blocksDamage} 에 있다.</li>
	 *   <li><b>증강 무적</b> — {@code invulnerable}(「본진이 바뀐다」·교환 세트 3단계)이 걸린 동안
	 *       피해를 버린다. 바닐라 무적처럼 {@code #bypasses_invulnerability}(공허·{@code /kill})는
	 *       통과시킨다. {@link com.sharedfate.perk.PerkInvulnerability} 참고.</li>
	 *   <li><b>방패를 든 채 착지</b> — {@code shield_fall_immunity} 를 가진 팀원이 방패로 막는
	 *       중에 받는 낙하 피해는 통째로 버린다. 배율을 0 으로 깎지 않고 여기서 버리는 이유는
	 *       {@link com.sharedfate.perk.effect.ShieldFallImmunityEffect} 에 있다. 낙하가 아닌
	 *       피해는 {@link PerkDamage#blocksFallDamage} 첫 줄에서 곧바로 빠져나간다.
	 *       <b>버리기 전에</b> 방패를 막은 양의 다섯 배로 깎는다(0.45.0-dev 에서 열 배 → 다섯 배) — 그것이 이 증강의 대가다.</li>
	 *   <li><b>공유 상태이상의 중복 피해</b> — 아래 설명 참고.</li>
	 *   <li><b>몹에게 받은 한 대</b> — {@code damage_ward} 를 고른 사람은 쿨타임마다 한 번, 몹이
	 *       준 피해를 통째로 버린다. 낙하 면역과 같은 이유로 배율 0 이 아니라 여기서 버린다.
	 *       {@link com.sharedfate.perk.effect.DamageWardEffect} 참고. 이 검사만은 <b>맨 마지막</b>
	 *       이어야 한다 — 참이 되는 순간 쿨타임이 시작되므로, 앞의 규칙들이 이미 버릴 피해에
	 *       한 번을 낭비하면 안 된다.</li>
	 * </ol>
	 *
	 * <p><b>「완충」 몫에는 낙하 방패·공유 상태이상 중복·광역 중복을 다시 돌리지 않는다.</b> 몫은
	 * 처음 맞을 때 이 검사들을 이미 지났고, 큐에서 떼어 낸 뒤 들어오므로 여기서 버리면 남은 피해가
	 * 그대로 사라진다. 그래서 {@link SpreadDamageManager#receivingSlice} 가 참이면 앞의 멈춤 검사
	 * (증강 선택·회차 시작 전·시련 화면)와 맨 끝의 「호위」만 돈다. 호위가 몫에 쓰이는 것은 알고 둔
	 * 동작이다. 근거는 2026-10-06 검토에서 확정된 문제, 자세한 까닭은
	 * {@code SpreadDamageManager.deliver} 에 있다.
	 *
	 * <p>{@code false} 를 돌려주면 바닐라 입장에서는 "피해가 들어가지 않았다"와 같다. 체력·흡수·
	 * 무적시간·피격 애니메이션 어느 것도 건드리지 않으므로 {@code StatMirror} 가 다음 틱에 관측할
	 * 델타도 0 이고, {@code DamageLedger} 에도 이 몫이 기록되지 않는다.
	 *
	 * <p>배율을 먹이는 {@link #sharedfate$applyPerkDamageMultipliers} 와 같은 HEAD 에 붙지만
	 * 순서는 상관없다. 버릴 피해면 배율을 곱한 값도 함께 버려지고, 실제로 피해를 받는 대표
	 * 한 명에게는 배율이 정확히 한 번 걸린다. 즉 증강의 {@code damage_taken} 배율은
	 * 팀원 수만큼이 아니라 1인분에만 곱해진다.
	 */
	@Inject(method = "hurtServer", at = @At("HEAD"), cancellable = true)
	private void sharedfate$skipDuplicateSharedEffectDamage(ServerLevel level, DamageSource source,
			float amount, CallbackInfoReturnable<Boolean> callback) {
		LivingEntity self = (LivingEntity) (Object) this;
		// 시련 룰렛도 시간을 멈춘다. 바닐라 정지는 플레이어를 얼리지 않으므로 화면을 읽는
		// 4초 사이에 용암·낙하·불이 그대로 들어온다 — 증강 선택과 같은 이유로 여기서 버린다.
		if (PerkChoiceSession.blocksDamage(self) || GameStartManager.blocksDamage(self)
				|| com.sharedfate.sync.TrialFreeze.blocksDamage(self)
				|| com.sharedfate.sync.TrialEntrance.blocksDamage(self, source)) {
			callback.setReturnValue(false);
			return;
		}
		// 증강 무적(「본진이 바뀐다」·교환 세트 3단계). 위의 멈춤들과 달리 공허·/kill 은 통과시킨다.
		// 방패를 깎거나 「호위」를 쓰기 전이어야 한다 — 어차피 안 들어갈 피해다.
		if (com.sharedfate.perk.PerkInvulnerability.blocksDamage(self, source)) {
			callback.setReturnValue(false);
			return;
		}
		// 「완충」이 미뤄 둔 몫을 이 사람에게 넣는 중이면 아래 셋을 건너뛴다. 처음 맞을 때 이미 지난
		// 검사이고, 몫은 떼어 낸 뒤라 여기서 버리면 그대로 사라진다 — 떨어진 뒤 방패를 들면 남은 낙하
		// 몫이 지워지고, 같은 틱에 같은 몹이 팀원을 때렸으면 몫이 광역 중복으로 버려졌다(2026-10-06
		// 검토에서 확정된 문제). 「호위」는 일부러 남긴다 — SpreadDamageManager.deliver 참고.
		boolean firstHit = !SpreadDamageManager.receivingSlice(self);
		if (firstHit && PerkDamage.blocksFallDamage(self, source)) {
			// 막아 준 대가로 방패가 크게 닳는다. 피해를 버리기 <b>전에</b> 깎아야 막은 양을 안다.
			PerkDamage.wearShieldForBlockedFall(self, amount);
			callback.setReturnValue(false);
			return;
		}
		if (firstHit && SharedEffectDamage.isDuplicateEffectDamage(self)) {
			callback.setReturnValue(false);
			return;
		}
		// 방패로 막을 사람은 광역 중복 검사에서 뺀다. 이 검사는 바닐라 방패 판정보다 먼저라, 넣어 두면
		// 팀원이 먼저 맞았을 때 막는 사람 몫이 방패에 닿기도 전에 버려지고(방패 소리·내구도 없이 팀
		// 체력만 깎임), 막는 사람이 먼저면 그 사람이 「이번 공격」 자리를 차지한 채 0 으로 막혀 팀원
		// 전원이 그 공격을 안 맞았다. 막는 사람의 피해는 방패가 0 으로 만드니 따로 세지 않아도 된다.
		if (firstHit && !PerkDamage.shieldWouldBlock(self, source, amount)
				&& SharedAreaDamage.isDuplicateAreaDamage(self, source)) {
			callback.setReturnValue(false);
			return;
		}
		// 「호위」는 맨 마지막이다. 참을 돌려주는 순간 그 사람의 쿨타임이 시작되므로, 앞에서 이미
		// 버려질 피해에 한 번을 낭비하지 않으려면 다른 모든 검사 뒤여야 한다.
		//
		// 그리고 바닐라가 피격 쿨타임 안에서 버릴 몫도 미리 덜어 낸다. 좀비 셋에게 동시에 맞으면
		// 실제로 아픈 것은 첫 대뿐인데, 그 판정 없이는 「호위」가 어차피 0 이 될 두 번째 대에
		// 소모된다.
		if (effectiveAmount(source, amount) > 0.0F
				&& PerkDamage.blocksMobDamage(level, self, source, amount)) {
			callback.setReturnValue(false);
		}
	}

	/**
	 * 인자 셋 중 {@code float amount}(로컬 3번)만 바꾼다. {@code argsOnly} 로 지역변수는 건드리지
	 * 않고, 앞쪽 인자 둘은 캡처해 피해원을 넘겨받는다.
	 *
	 * <p>증강 배율을 먹인 값에 이어서 「난이도 상승」배율을 곱한다. 같은 자리에 두 mixin 이
	 * 붙으면 어느 쪽이 먼저 도는지가 우선순위에 달려 눈에 안 보인다. 둘 다 곱셈이라 순서는
	 * 어차피 결과를 바꾸지 않는다.
	 *
	 * <p>「완충」은 여기서 미루지 않는다. 미루는 자리는 방패 판정 바로 뒤의
	 * {@link #sharedfate$deferAfterShield} 다. 예전에는 여기서 미뤄 피해를 0 으로 넘겼고, 그래서
	 * 방패가 막을 양이 없어 완충을 가진 사람은 처음 맞을 때 방패로 막지 못했다.
	 */
	@ModifyVariable(method = "hurtServer", at = @At("HEAD"), argsOnly = true, index = 3)
	private float sharedfate$applyPerkDamageMultipliers(float amount, ServerLevel level, DamageSource source) {
		LivingEntity self = (LivingEntity) (Object) this;
		// 미뤄 두었던 몫이 다시 들어오는 중이면 배율을 다시 걸지 않는다 — 배율은 미룰 때 이미
		// 걸었다. 다만 몫은 Player.hurtServer 를 지나며 바닐라 난이도 배율을 한 번 더 맞고
		// 내려오므로(어려움이면 몹 피해가 2.25배가 됐다), 넣으려던 몫 그대로 되돌린다.
		if (SpreadDamageManager.isDeliveringSlice()) {
			return SpreadDamageManager.sliceArrival(self, amount);
		}
		// 「무엇에 맞았나」를 여기서 적어 둔다. 실제로 기록하는 자리(StatMirror)는 체력이 얼마나
		// 줄었는지만 보고 출처를 모른다. 사망 알림을 끈 팀에서는 이것이 죽은 까닭을 아는
		// 유일한 단서가 된다.
		// 눈덩이처럼 밀침만 주는 공격이 같은 틱의 실제 피해 출처를 덮지 않게 한다.
		if (amount > 0.0F && self instanceof net.minecraft.server.level.ServerPlayer victim) {
			com.sharedfate.sync.DamageLedger.noteSource(victim, source);
		}
		// 최후의 저항의 고정 피해는 증강 배율도 「난이도 상승」도 받지 않는다 — 적힌 값 그대로다
		// (사람이 정한 것 2026-11-07, DragonTrueDamage).
		if (com.sharedfate.sync.DragonTrueDamage.is(source)) {
			return amount;
		}
		float scaled = PerkDamage.scale(self, source, amount);
		return DifficultyEscalation.scaleDamage(source, scaled);
	}

	/**
	 * 「완충」이 피해를 미뤄 가는 자리. <b>방패가 막고 남은 양</b>만 미룬다.
	 *
	 * <p>26.4에서는 방패로 막은 경우에만 피해를 빼서 저장한다. 저장 지점에 끼면 방패가 없는
	 * 피해는 나뉘지 않는다. 두 갈래가 다시 합쳐진 직후인 동결 피해 검사 앞에서 한 번만 나눈다.
	 */
	@ModifyVariable(method = "hurtServer", at = @At(value = "FIELD",
			target = "Lnet/minecraft/tags/DamageTypeTags;IS_FREEZING:Lnet/minecraft/tags/TagKey;"), index = 3)
	private float sharedfate$deferAfterShield(float amount, ServerLevel level, DamageSource source) {
		return SpreadDamageManager.intercept((LivingEntity) (Object) this, source, amount);
	}

	/**
	 * 「완충」이 나눠 넣는 몫은 방패에 막히지 않는다.
	 *
	 * <p>사람 말 「이미 나눠 피해받을 때 방패 올려도 막으면 안 돼」(2026-10-04). 몫은 이미 맞은
	 * 피해를 나눠 넣는 것이다. 막은 양 0 을 돌려주면 {@code applyItemBlocking} 안의 방패 내구도
	 * 소모와 때린 쪽 밀쳐내기도 함께 빠진다.
	 *
	 * <p>{@code applyItemBlocking} 은 26.3 공통 jar 에서 {@code LivingEntity} 만 선언한다 —
	 * {@code Player}·{@code ServerPlayer}·{@code Avatar} 모두 재정의하지 않으므로 이 본문이 그대로
	 * 돈다. 부르는 곳은 {@code hurtServer} 와 염소 들이받기({@code RamTarget}) 둘이다.
	 * {@link SpreadDamageManager#ignoresShield} 는 몫을 그 사람에게 넣는 중에만 참이라 다른
	 * 길에는 손대지 않고, 몫이 하나도 없으면 첫 줄에서 곧바로 거짓이다.
	 */
	@Inject(method = "applyItemBlocking", at = @At("HEAD"), cancellable = true)
	private void sharedfate$sliceIgnoresShield(ServerLevel level, DamageSource source, float amount,
			CallbackInfoReturnable<java.util.Optional<Float>> callback) {
		if (SpreadDamageManager.ignoresShield((LivingEntity) (Object) this)) {
			callback.setReturnValue(java.util.Optional.empty());
		}
	}

	/**
	 * 「몽둥이찜질」({@code weapon_knockback})의 넉백을 이 자리에서 갈아 끼운다.
	 *
	 * <p>근접 공격의 추가 넉백이 정해지는 자리는
	 * {@code LivingEntity.getKnockback(Entity, DamageSource)} 하나다. 바이트코드로 보면
	 * {@code Player.attack} 이 {@code causeExtraKnockback(대상, getKnockback(대상, 피해원) + 질주보정, …)}
	 * 로 넘기고, {@code getKnockback} 자신은
	 * {@code EnchantmentHelper.modifyKnockback(…, 속성값) / 2} 를 돌려준다. <b>여기서 {@code this}
	 * 는 때리는 쪽이고 첫 인자가 맞는 쪽이다</b> — 그래서 이 한 자리에서 「누가 때리는가」와
	 * 「누구를 때리는가」를 모두 알 수 있고, 플레이어를 뺀다는 약속을 지킬 수 있다.
	 *
	 * <p>바닐라 속성 {@code minecraft:attack_knockback} 으로는 안 된다. 등록값이
	 * {@code RangedAttribute(0, 0, 5)} 라 5 에서 잘리고, 속성은 때리는 사람에게 붙는 값이라 맞는
	 * 쪽이 플레이어인지 알 수 없기 때문이다. 자세한 근거는
	 * {@link com.sharedfate.perk.effect.WeaponKnockbackEffect} 머리말에 있다.
	 *
	 * <p>{@code LivingEntity} 는 이 mixin 이 이미 잡고 있는 클래스라 <b>새 mixin 도 등록도
	 * 필요 없다.</b>
	 *
	 * <p>{@code RETURN} 에 붙어 원래 값을 읽고, <b>더 큰 경우에만</b> 갈아 끼운다. 넉백 인챈트가
	 * 이미 더 세게 붙어 있으면 그쪽이 그대로 이기므로 이 증강이 무기를 약하게 만드는 일은 없다.
	 * 걸릴 것이 없으면 {@link com.sharedfate.perk.PerkDamage#weaponKnockback} 이 음수를 돌려주고,
	 * 넉백은 언제나 0 이상이라 그 값이 원래 값을 이기는 일도 없다.
	 */
	@Inject(method = "getKnockback", at = @At("RETURN"), cancellable = true)
	private void sharedfate$applyPerkWeaponKnockback(Entity target, DamageSource source,
			CallbackInfoReturnable<Float> callback) {
		float perk = PerkDamage.weaponKnockback((LivingEntity) (Object) this, target);
		if (perk > callback.getReturnValueF()) {
			callback.setReturnValue(perk);
		}
	}

	/**
	 * 이번 공격이 <b>실제로</b> 줄 피해. 피격 쿨타임에 걸려 버려질 몫을 덜어 낸 값이다.
	 *
	 * <p>판정 자체는 {@link PerkDamage#effectiveAmount} 에 순수 계산으로 떼어 두었다. 믹스인
	 * 안의 {@code private} 메서드는 밖에서 부를 길이 없어 시험이 닿지 않고, 닿지 않는 판정은
	 * 판올림 때 조용히 썩는다 — 실제로 그렇게 한 번 썩었다. 이 저장소가
	 * {@code GameOverCountdown}·{@code VictoryTeamResolver.resolve} 에서 쓰는 방식과 같다.
	 *
	 * <p>여기 남는 것은 <b>{@code @Shadow} 로 끌어온 두 칸을 읽어 넘기는 일</b>뿐이다.
	 * {@link #damageCooldownTime} 이 어떤 칸이고 왜 {@code Entity.invulnerableTime} 이 아닌지는
	 * 그쪽 머리말에 있다.
	 */
	private float effectiveAmount(DamageSource source, float amount) {
		return PerkDamage.effectiveAmount(amount, this.lastHurt, this.damageCooldownTime,
				source.is(DamageTypeTags.BYPASSES_COOLDOWN));
	}


	/** 무적시간 차액과 일반 타격은 서로 배타적이다. 플레이어의 재정의도 같은 호출을 지난다. */
	@WrapOperation(method = "hurtServer", at = @At(value = "INVOKE", target =
			"Lnet/minecraft/world/entity/LivingEntity;actuallyHurt(Lnet/minecraft/server/level/ServerLevel;"
					+ "Lnet/minecraft/world/damagesource/DamageSource;F)V"), require = 2)
	private void sharedfate$measureLoss(LivingEntity victim, ServerLevel level, DamageSource source,
			float amount, Operation<Void> original) {
		float before = victim.getHealth();
		original.call(victim, level, source, amount);
		PerkTriggers.onHealthLoss(victim, source, before, victim.getHealth());
	}
}
