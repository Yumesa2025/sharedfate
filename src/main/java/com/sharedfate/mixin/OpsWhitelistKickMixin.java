package com.sharedfate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sharedfate.ops.OpsMode;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserWhiteList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MinecraftServer.class)
abstract class OpsWhitelistKickMixin {
	@WrapOperation(method = "kickUnlistedPlayers", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/players/UserWhiteList;isWhiteListed(Lnet/minecraft/server/players/NameAndId;)Z"))
	private boolean sharedfate$keepObserver(UserWhiteList list, NameAndId profile, Operation<Boolean> original) {
		return OpsMode.isObserver(profile.id()) || original.call(list, profile);
	}
}
