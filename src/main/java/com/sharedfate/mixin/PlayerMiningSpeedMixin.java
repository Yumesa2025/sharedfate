package com.sharedfate.mixin;

import com.sharedfate.perk.PerkBlockBreaks;
import com.sharedfate.sync.TrialCrystalGuard;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 채굴 속도에 끼어드는 <b>단 하나의</b> 자리. 둘이 여기를 탄다.
 *
 * <ul>
 *   <li>{@code mining_speed} 증강 — 실버 7 「광맥 감각」의 대가. <b>지금 실제로 도는 쪽은
 *       이것뿐이다.</b></li>
 *   <li>시련의 채굴 무뎌짐
 *       ({@link com.sharedfate.sync.TrialCrystalGuard#DIG_SLOWDOWN_MULTIPLIER}). ⚠⚠
 *       <b>2026-10-01 현재 이것을 켜는 카드가 하나도 없다</b> — 「쇠창살과 무딘 곡괭이」가
 *       채굴 피로 I → 직접 15% 감소를 거쳐 왔다가, 사람이 「무딘곡괭이는 채굴감소 없앳으니
 *       이름 변경해」라고 해서 그 몫을 통째로 걷고 「다시 선 쇠창살」이 되었다. 아래 호출은
 *       남겨 두었다 — <b>이 믹스인을 증강이 함께 쓰므로 한쪽을 걷으려다 둘 다 걷으면 증강이
 *       죽는다.</b> 되살리려면 카드에 {@code digSlowdown = true} 를 적으면 된다.
 *       <b>믹스인을 새로 만들지 않은</b> 까닭도 그대로다 — 잡을 자리가 같으니 파일을 하나 더
 *       만들면 {@code sharedfate.mixins.json} 에 줄이 늘고, 재정의되는 메서드에 거는 사고를 낼
 *       자리가 하나 늘 뿐이다</li>
 * </ul>
 *
 * <p>둘을 <b>곱해서</b> 먹인다. 함께 걸리면 곱이 맞는다 — 증강이 0.7 이고 시련이 0.85 면
 * 0.595 다. 각자 자기 몫만 보고 계산하므로 순서도 상관없다.
 *
 * <p>26.2 에서 "이 플레이어가 이 블록을 얼마나 빨리 캐는가"가 한 숫자로 정해지는 곳은
 * {@code Player.getDestroySpeed(BlockState)} 하나다. 도구 등급·효율 마법·성급함·채굴 피로·
 * 물속·공중까지 전부 여기서 합쳐지고, 진행도를 세는 쪽
 * ({@code BlockStateBase.getDestroyProgress} → {@code ServerPlayerGameMode.tick})은 그 결과만
 * 받아 간다. 그래서 여기 한 곳만 잡으면 모든 경로가 같은 값을 본다.
 *
 * <p>RETURN 에 붙는 이유는 바닐라가 계산을 다 끝낸 값에 배율을 곱해야 하기 때문이다. HEAD 에서
 * 끼어들면 도구·마법·상태이상이 아직 반영되지 않은 값을 보게 된다.
 *
 * <h2>{@code ServerPlayer} 가 이 메서드를 재정의하지 않는다</h2>
 * <p>26.3 클래스 파일로 확인했다. 재정의하는 하위 클래스가 있으면 이 믹스인은 <b>한 번도 돌지
 * 않으면서 빌드도 로그도 통과한다</b> — 이 저장소가 {@code SlotExpandedLockMixin} 에서 실제로
 * 겪은 사고다. 판을 올리는 사람은 여기를 다시 확인할 것.
 *
 * <p>26.4 서버는 STOP 시 진행률이 0.7 이상이면 파괴를 허용한다. 광맥 감각의 감속이
 * 사라지지 않도록 클라이언트도 서버에서 받은 같은 블록 조건과 배율을 적용한다.
 */
@Mixin(Player.class)
public abstract class PlayerMiningSpeedMixin {
	@Inject(method = "getDestroySpeed", at = @At("RETURN"), cancellable = true)
	private void sharedfate$applyPerkMiningSpeed(BlockState state,
			CallbackInfoReturnable<Float> callback) {
		float original = callback.getReturnValueF();
		Player self = (Player) (Object) this;
		float scaled = PerkBlockBreaks.scaleDestroySpeed(self, state, original);
		// 시련의 채굴 무뎌짐. 블록을 가리지 않으므로 상태만 보고 곱한다.
		// ⚠ 지금 이것을 켜는 카드가 없어 늘 base 를 그대로 돌려준다. 떼지 않은 까닭은 위에.
		scaled = TrialCrystalGuard.scaleDestroySpeed(self, scaled);
		if (scaled != original) {
			callback.setReturnValue(scaled);
		}
	}
}
