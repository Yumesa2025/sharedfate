package com.sharedfate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.sharedfate.ops.OpsServer;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MinecraftServer.class)
abstract class OpsEmptyPauseMixin {
	// 26.4는 첫 호출로 일시정지를 판단하고 두 번째 호출은 로그에만 쓴다.
	// 일시정지 뒤에는 생성이 끝나도 청크를 내리고 저장하는 월드 틱이 없다.
	@ModifyExpressionValue(method = "tickServer", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/MinecraftServer;pauseWhenEmptySeconds()I", ordinal = 0))
	private int sharedfate$deferEmptyPause(int seconds) {
		return OpsServer.pregenerating((MinecraftServer) (Object) this) ? 0 : seconds;
	}
}
