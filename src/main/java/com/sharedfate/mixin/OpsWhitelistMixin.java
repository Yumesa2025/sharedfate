package com.sharedfate.mixin;

import com.sharedfate.ops.OpsMode;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.players.NameAndId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// 차단 목록과 정원 검사는 유지하고 화이트리스트만 예외로 한다.
@Mixin(DedicatedPlayerList.class)
abstract class OpsWhitelistMixin {
	@Inject(method = "isWhiteListed", at = @At("HEAD"), cancellable = true)
	private void sharedfate$observer(NameAndId profile, CallbackInfoReturnable<Boolean> result) {
		if (OpsMode.isObserver(profile.id())) result.setReturnValue(true);
	}
}
