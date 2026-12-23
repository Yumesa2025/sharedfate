package com.sharedfate.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.sharedfate.ops.OpsMode;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CommandSourceStack.class)
abstract class OpsAdminBroadcastMixin {
	// 다른 관리자에게 보내는 알림만 거른다. 실행자 본인의 결과와 서버 로그는 별도 호출이다.
	@WrapWithCondition(method = "broadcastToAdmins", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/level/ServerPlayer;sendSystemMessage(Lnet/minecraft/network/chat/Component;)V"))
	private static boolean sharedfate$allowAdminBroadcast(ServerPlayer player, Component message,
			MinecraftServer server, CommandSource source) {
		return !OpsMode.shouldHideAdminBroadcast(player.commandSource(), source, server);
	}
}
