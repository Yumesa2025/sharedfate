package com.sharedfate.mixin;

import com.sharedfate.perk.PerkShieldCombat;
import com.sharedfate.team.TeamLookup;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class IronWallMixin {
	@Inject(method = "getAttributeValue", at = @At("RETURN"), cancellable = true)
	private void sharedfate$ironWall(Holder<Attribute> attribute, CallbackInfoReturnable<Double> result) {
		if (attribute != Attributes.KNOCKBACK_RESISTANCE && attribute != Attributes.EXPLOSION_KNOCKBACK_RESISTANCE) return;
		if ((Object) this instanceof ServerPlayer player
				&& PerkShieldCombat.ironWall(TeamLookup.stateOf(player.getUUID()), attribute)) {
			result.setReturnValue(1.0D);
		}
	}
}
