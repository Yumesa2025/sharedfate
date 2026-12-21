package com.sharedfate.mixin;

import com.sharedfate.ops.OpsNameTags;
import net.minecraft.network.chat.ChatType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class OpsChatMixin {
	@Shadow public ServerPlayer player;

	@ModifyArg(method = "broadcastChatMessage", index = 2, at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/players/PlayerList;broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V"))
	private ChatType.Bound sharedfate$chat(ChatType.Bound original) {
		return OpsNameTags.chat(player, original);
	}
}
