package com.sharedfate.mixin;

import com.sharedfate.ops.OpsMode;
import com.sharedfate.ops.OpsServer;
import java.net.SocketAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerList.class)
abstract class OpsLoginMixin {
	@Inject(method = "canPlayerLogin", at = @At("RETURN"), cancellable = true)
	private void sharedfate$late(SocketAddress address, NameAndId profile,
			CallbackInfoReturnable<Component> result) {
		if (OpsServer.frozen()) {
			result.setReturnValue(Component.literal("이미 끝난 게임입니다."));
		} else if (OpsMode.enabled && OpsServer.late(profile.id())) {
			result.setReturnValue(Component.literal("이미 시작된 게임입니다"));
		}
	}
}
