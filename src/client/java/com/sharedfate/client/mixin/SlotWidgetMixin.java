package com.sharedfate.client.mixin;

import com.sharedfate.net.ClientModGate;
import com.sharedfate.client.ClientTeamState;
import com.sharedfate.inventory.ExpandedInventoryContainer;
import com.sharedfate.inventory.SelfPaintedSlot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.client.gui.components.inventory.SlotWidget;

@Mixin(SlotWidget.class)
public abstract class SlotWidgetMixin {
	private static final int RED = 0xFFFF3030;
	private static final int EXTRA_SLOT_BORDER = 0xFF373737;
	private static final int EXTRA_SLOT_INNER = 0xFF8B8B8B;

	@Inject(method = "extractWidgetRenderState", at = @At("HEAD"))
	private void sharedfate$drawExtraSlotBackground(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		if (!ClientModGate.active()) return;
		SlotWidget widget = (SlotWidget) (Object) this;
		Slot slot = widget.slot();
		int x = widget.getX() + 1;
		int y = widget.getY() + 1;
		// 크리에이티브 화면은 슬롯을 SlotWrapper 로 한 겹 감싸므로 그릇으로도 알아본다.
		boolean painted = slot instanceof SelfPaintedSlot
				|| slot.container instanceof ExpandedInventoryContainer;
		if (painted && slot.isActive()) {
			graphics.fill(x - 1, y - 1, x + 17, y + 17, EXTRA_SLOT_BORDER);
			graphics.fill(x, y, x + 16, y + 16, EXTRA_SLOT_INNER);
		}
	}

	@Inject(method = "extractWidgetRenderState", at = @At("RETURN"))
	private void sharedfate$markAllySlot(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		if (!ClientModGate.active()) return;
		SlotWidget widget = (SlotWidget) (Object) this;
		Slot slot = widget.slot();
		int x = widget.getX() + 1;
		int y = widget.getY() + 1;
		Minecraft client = Minecraft.getInstance();
		if (!ClientTeamState.inTeam() || client.player == null
				|| slot.container != client.player.getInventory()) {
			return;
		}
		if (!slot.isActive() || slot.getSection() != Slot.Section.HOTBAR) return;
		int hotbarSlot = slot.getContainerSlot();
		if (hotbarSlot >= 36 && hotbarSlot < 45) {
			hotbarSlot -= 36;
		}
		if (hotbarSlot >= 0 && hotbarSlot < 9
				&& ClientTeamState.isAllyUsingHotbarSlot(hotbarSlot)) {
			graphics.outline(x - 1, y - 1, 18, 18, RED);
		}
	}
}
