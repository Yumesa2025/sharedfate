package com.sharedfate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.sharedfate.sync.StatMirror;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Player.class)
public abstract class PlayerOathDamageMixin {
	@ModifyExpressionValue(method = "actuallyHurt", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/player/Player;getDamageAfterMagicAbsorb(Lnet/minecraft/world/damagesource/DamageSource;F)F"))
	private float sharedfate$recordBypass(float amount, @Local(argsOnly = true) DamageSource source) {
		if ((Object) this instanceof ServerPlayer player && source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
			StatMirror.recordBypass(player.getUUID(), amount);
		}
		return amount;
	}
}
