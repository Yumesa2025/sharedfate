package com.sharedfate.client.mixin;

import com.sharedfate.net.ClientModGate;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.sharedfate.enchant.EnchantmentDiamondCost;
import com.sharedfate.enchant.EnchantmentTableRules;
import net.minecraft.client.gui.components.inventory.EnchantmentOptionButton;
import net.minecraft.resources.Identifier;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EnchantmentOptionButton.class)
public abstract class EnchantmentOptionButtonMixin {
	/**
	 * 단추 왼쪽의 청금석 개수 그림(1·2·3)을 세 칸 모두 「3」으로 그린다.
	 *
	 * <p>바닐라는 칸 번호로 그림 배열을 고른다. 배열을 세 번째 그림으로만 채운 것으로 바꿔 끼운다.
	 */
	@ModifyExpressionValue(
			method = "extractContents",
			at = @At(
					value = "FIELD",
					target = "Lnet/minecraft/client/gui/components/inventory/EnchantmentOptionButton;"
							+ "ENABLED_LEVEL_SPRITES:[Lnet/minecraft/resources/Identifier;",
					opcode = Opcodes.GETSTATIC
			),
			require = 1,
			allow = 1
	)
	private Identifier[] sharedfate$threeLapisSprites(Identifier[] sprites) {
		if (!ClientModGate.active()) return sprites;
		return sharedfate$lastSpriteOnly(sprites);
	}

	@ModifyExpressionValue(
			method = "extractContents",
			at = @At(
					value = "FIELD",
					target = "Lnet/minecraft/client/gui/components/inventory/EnchantmentOptionButton;"
							+ "DISABLED_LEVEL_SPRITES:[Lnet/minecraft/resources/Identifier;",
					opcode = Opcodes.GETSTATIC
			),
			require = 1,
			allow = 1
	)
	private Identifier[] sharedfate$threeLapisDisabledSprites(Identifier[] sprites) {
		if (!ClientModGate.active()) return sprites;
		return sharedfate$lastSpriteOnly(sprites);
	}

	@Unique
	private static Identifier[] sharedfate$lastSpriteOnly(Identifier[] sprites) {
		int index = EnchantmentTableRules.LAPIS_COST - 1;
		if (sprites.length <= index) {
			return sprites;
		}
		Identifier[] same = new Identifier[sprites.length];
		java.util.Arrays.fill(same, sprites[index]);
		return same;
	}
	/** 단추에 찍히는 숫자와 회색 판정의 기준값을 다이아몬드 개수로 바꾼다. */
	@ModifyExpressionValue(
			method = "extractContents",
			at = @At(
					value = "FIELD",
					target = "Lnet/minecraft/world/inventory/EnchantmentMenu;costs:[I",
					opcode = Opcodes.GETFIELD
			),
			require = 1,
			allow = 1
	)
	private int[] sharedfate$diamondCostsOnButtons(int[] costs) {
		if (!ClientModGate.active()) return costs;
		return EnchantmentDiamondCost.displayCosts(costs);
	}
}
