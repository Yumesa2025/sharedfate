package com.sharedfate.mixin;

import com.sharedfate.sync.EffectSync;
import net.minecraft.world.effect.MobEffectInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 효과 종류가 같아도 소집·인계로 생긴 층만 팀 공유에서 제외한다. */
@Mixin(MobEffectInstance.class)
public abstract class PersonalEffectMixin implements EffectSync.PersonalEffect {
	@Unique private boolean sharedfate$personal;

	@Override
	public boolean sharedfate$isPersonal() {
		return sharedfate$personal;
	}

	@Override
	public void sharedfate$setPersonal(boolean personal) {
		sharedfate$personal = personal;
	}

	// 복사 생성자와 숨은 효과 복원이 함께 쓰는 경로다.
	@Inject(method = "setDetailsFrom", at = @At("RETURN"))
	private void sharedfate$copySource(MobEffectInstance source, CallbackInfo ci) {
		sharedfate$personal = ((EffectSync.PersonalEffect) source).sharedfate$isPersonal();
	}

	// 26.4는 더 강한 층을 올리거나 같은 등급의 시간을 연장할 때만 duration을 쓴다.
	@Inject(method = "update", at = @At(value = "FIELD",
			target = "Lnet/minecraft/world/effect/MobEffectInstance;duration:I",
			opcode = org.objectweb.asm.Opcodes.PUTFIELD), require = 2)
	private void sharedfate$replaceSource(MobEffectInstance source, CallbackInfoReturnable<Boolean> cir) {
		sharedfate$personal = ((EffectSync.PersonalEffect) source).sharedfate$isPersonal();
	}
}
