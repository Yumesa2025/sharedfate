package com.sharedfate.client.mixin;

import com.sharedfate.client.SharedFateClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "snownee.jade.overlay.OverlayRenderer", remap = false)
abstract class JadeOverlayMixin {
	// Jade 26.4.1은 틱 상태가 없으면 beforeRender 콜백을 건너뛰므로 그리기 입구에서 막는다.
	@Inject(method = "renderOverlay(Lsnownee/jade/impl/ui/BoxElementImpl;Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
			at = @At("HEAD"), cancellable = true, require = 0)
	private static void sharedfate$hideJade(CallbackInfo ci) {
		if (SharedFateClient.hideJadeOverlay()) ci.cancel();
	}
}
