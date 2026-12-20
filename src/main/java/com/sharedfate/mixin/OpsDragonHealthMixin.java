package com.sharedfate.mixin;

import com.sharedfate.net.ClientModGate;
import com.sharedfate.ops.OpsMode;
import com.sharedfate.sync.DragonTrialManager;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AttributeInstance.class)
abstract class OpsDragonHealthMixin {
	/** 바닐라 최대 체력 상한 1024는 운영 시련 드래곤의 저장된 강화에만 적용하지 않는다. */
	@Inject(method = "getValue", at = @At("RETURN"), cancellable = true)
	private void sharedfate$dragonHealth(CallbackInfoReturnable<Double> result) {
		if (!OpsMode.enabled || result.getReturnValueD() < 1024 || !ClientModGate.enabledOnCurrentThread()) return;
		AttributeInstance instance = (AttributeInstance) (Object) this;
		var boost = instance.getModifier(DragonTrialManager.HEALTH_MODIFIER_ID);
		if (boost != null) result.setReturnValue(instance.getBaseValue() * (1 + boost.amount()));
	}
}
