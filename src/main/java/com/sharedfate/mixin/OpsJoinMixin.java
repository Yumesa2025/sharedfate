package com.sharedfate.mixin;

import com.sharedfate.ops.OpsNameTags;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerList.class)
abstract class OpsJoinMixin {
	// 바닐라 접속 방송은 Fabric JOIN보다 먼저 표시 이름을 조회한다.
	@Inject(method = "placeNewPlayer", at = @At("HEAD"))
	private void sharedfate$loadProfile(Connection connection, ServerPlayer player, CommonListenerCookie cookie, CallbackInfo ci) {
		OpsNameTags.beforeJoin(player);
	}
}
