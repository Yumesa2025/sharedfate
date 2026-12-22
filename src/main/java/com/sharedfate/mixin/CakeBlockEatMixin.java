package com.sharedfate.mixin;

import com.sharedfate.perk.PerkFoodRules;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodConstants;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** 케이크 한 조각도 일반 음식과 같은 섭취 규칙을 거친다. */
@Mixin(CakeBlock.class)
public abstract class CakeBlockEatMixin {
	@Redirect(method = "eat",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/food/FoodData;eat(IF)V"))
	private static void sharedfate$feedSlice(FoodData foodData, int nutrition, float saturationModifier,
			LevelAccessor level, BlockPos pos, BlockState state, Player player) {
		FoodProperties slice = new FoodProperties(nutrition,
				FoodConstants.saturationByModifier(nutrition, saturationModifier), false);
		PerkFoodRules.consume(foodData, slice, player);
	}
}
