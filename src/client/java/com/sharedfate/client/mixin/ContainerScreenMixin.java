package com.sharedfate.client.mixin;

import com.sharedfate.net.ClientModGate;
import com.sharedfate.client.ClientTeamState;
import com.sharedfate.inventory.ExpandedInventoryManager;
import com.sharedfate.inventory.ExpandedMenuLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 추가 27칸을 <b>모든 창에서 플레이어 인벤토리 바로 아래</b>에 그린다.
 *
 * <h2>칸은 창 안에 있어야 한다</h2>
 *
 * <p>바닐라 {@code AbstractContainerScreen.mouseClicked} 는 누른 자리가 창 넓이·높이 밖이면
 * <b>가리키는 칸이 있어도 무시하고</b> 슬롯 번호를 -999(= 버리기)로 덮어쓴다. 칸이 창
 * <b>안</b>에 있고 창 높이도 그만큼 커져 있으면 바닐라가 스스로 「창 안」이라고 판정하므로
 * 따로 막을 것이 없다.
 *
 * <h2>배경은 바닐라 인벤토리 그림을 잘라 쓴다</h2>
 *
 * <p>창마다 배경 그림이 다르지만 <b>아래쪽 인벤토리 부분은 모두 같은 모양</b>이다.
 * 그래서 창이 제 배경을 다 그린 뒤에 {@code inventory.png} 에서 「세 줄」과 「칸막이 +
 * 핫바」를 잘라 덮는다. 창마다 코드를 따로 둘 필요가 없다.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class ContainerScreenMixin {
	/**
	 * 인벤토리 첫 줄 y 에서 그림 띠의 위쪽까지. 칸은 띠보다 1px 아래에서 시작한다.
	 *
	 * <p>바닐라 세 줄 바로 아래라 <b>해금 수와 무관하게 고정</b>이다. 달라지는 것은 그 아래로
	 * 몇 줄을 그리느냐뿐이다.
	 */
	@Unique
	private static final int BAND_OFFSET = ExpandedInventoryManager.EXTRA_TOP_OFFSET_FIXED - 1;

	/** 지금 이 팀에 열려 있는 추가 칸 수. 서버가 보내 준 값이다. */
	@Unique
	private static int sharedfate$unlocked() {
		return ExpandedInventoryManager.clientUnlockedSlots();
	}
	/** {@code inventory.png} 에서 인벤토리 한 줄이 있는 자리. */
	@Unique
	private static final int ROW_SOURCE_Y = 119;
	/** 인벤토리와 핫바 사이 칸막이. */
	@Unique
	private static final int SEPARATOR_SOURCE_Y = 137;
	@Unique
	private static final int SEPARATOR_HEIGHT = 4;
	/** 핫바 띠. */
	@Unique
	private static final int HOTBAR_SOURCE_Y = 141;
	@Unique
	private static final int HOTBAR_HEIGHT = 25;
	/** 바닐라 인벤토리 그림의 넓이. */
	@Unique
	private static final int PANEL_WIDTH = 176;
	@Unique
	private static final int TEXTURE_SIZE = 256;

	@Unique
	private boolean sharedfate$baseImageHeightKnown;
	@Unique
	private int sharedfate$baseImageHeight;

	@Inject(method = "init", at = @At("HEAD"))
	private void sharedfate$prepareExpandedLayout(CallbackInfo ci) {
		if (!ClientModGate.active()) return;
		Minecraft client = Minecraft.getInstance();
		if (client.player != null && ExpandedInventoryManager.enabled()) {
			ExpandedInventoryManager.setClientTeamActive(client.player, ClientTeamState.inTeam());
		}
		sharedfate$applyImageHeight();
	}

	/** 회차 중에 팀에 들어가거나 나가면 창 높이가 곧바로 따라가야 한다. */
	@Inject(method = "containerTick", at = @At("HEAD"))
	private void sharedfate$followTeamChanges(CallbackInfo ci) {
		if (!ClientModGate.active()) return;
		if (sharedfate$applyImageHeight()) {
			Screen self = (Screen) (Object) this;
			self.resize(self.width, self.height);
		}
	}

	@Inject(method = "extractSlots", at = @At("HEAD"))
	private void sharedfate$drawExtraPanel(
			GuiGraphicsExtractor graphics, CallbackInfo ci) {
		if (!ClientModGate.active()) return;
		int inventoryTop = sharedfate$expandedInventoryTop();
		if (inventoryTop < 0) {
			return;
		}
		// 인벤토리가 창 왼쪽에 붙어 있지 않은 창도 있다(주민 거래 등). 추가 첫 칸의
		// x 에서 되짚어 인벤토리 그림의 왼쪽 끝을 구한다.
		AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) this;
		int panelLeft = accessor.sharedfate$getLeftPos() + sharedfate$extraSlot().x - 8;
		int bandTop = accessor.sharedfate$getTopPos() + inventoryTop + BAND_OFFSET;
		int rows = ExpandedInventoryManager.rowsFor(sharedfate$unlocked());
		for (int row = 0; row < rows; row++) {
			graphics.blit(GuiPipeline.TEXTURED, AbstractContainerScreen.INVENTORY_LOCATION,
					panelLeft, bandTop + row * ExpandedInventoryManager.SLOT_PITCH,
					0.0F, (float) ROW_SOURCE_Y,
					PANEL_WIDTH, ExpandedInventoryManager.SLOT_PITCH,
					TEXTURE_SIZE, TEXTURE_SIZE);
		}
		int separatorTop = bandTop + rows * ExpandedInventoryManager.SLOT_PITCH;
		graphics.blit(GuiPipeline.TEXTURED, AbstractContainerScreen.INVENTORY_LOCATION,
				panelLeft, separatorTop, 0.0F, (float) SEPARATOR_SOURCE_Y,
				PANEL_WIDTH, SEPARATOR_HEIGHT, TEXTURE_SIZE, TEXTURE_SIZE);
		graphics.blit(GuiPipeline.TEXTURED, AbstractContainerScreen.INVENTORY_LOCATION,
				panelLeft, separatorTop + SEPARATOR_HEIGHT, 0.0F, (float) HOTBAR_SOURCE_Y,
				PANEL_WIDTH, HOTBAR_HEIGHT, TEXTURE_SIZE, TEXTURE_SIZE);
	}

	/** 추가 첫 칸. {@link #sharedfate$expandedInventoryTop()} 가 0 이상일 때만 부른다. */
	@Unique
	private Slot sharedfate$extraSlot() {
		AbstractContainerMenu menu = ((AbstractContainerScreen<?>) (Object) this).getMenu();
		return menu.getSlot(((ExpandedMenuLayout) menu).sharedfate$extraSlotStart());
	}


	/**
	 * 창 높이를 지금 상태에 맞춘다.
	 *
	 * @return 높이가 바뀌었으면 참
	 */
	@Unique
	private boolean sharedfate$applyImageHeight() {
		AbstractContainerScreenAccessor screen = (AbstractContainerScreenAccessor) this;
		if (!sharedfate$baseImageHeightKnown) {
			sharedfate$baseImageHeight = screen.sharedfate$getImageHeight();
			sharedfate$baseImageHeightKnown = true;
		}
		int wanted = sharedfate$baseImageHeight
				+ (sharedfate$expandedInventoryTop() >= 0
						? ExpandedInventoryManager.panelHeightFor(sharedfate$unlocked()) : 0);
		if (screen.sharedfate$getImageHeight() == wanted) {
			return false;
		}
		screen.sharedfate$setImageHeight(wanted);
		return true;
	}

	/**
	 * 추가 칸이 지금 보이고 있으면 인벤토리 첫 줄의 y 를, 아니면 -1 을 돌려준다.
	 *
	 * <p>크리에이티브 화면은 탭 구조가 달라 옆에 따로 붙이므로 여기서 뺀다.
	 */
	@Unique
	private int sharedfate$expandedInventoryTop() {
		if ((Object) this instanceof CreativeModeInventoryScreen) {
			return -1;
		}
		AbstractContainerMenu menu = ((AbstractContainerScreen<?>) (Object) this).getMenu();
		if (!(menu instanceof ExpandedMenuLayout layout)) {
			return -1;
		}
		int extraStart = layout.sharedfate$extraSlotStart();
		int inventoryTop = layout.sharedfate$inventoryTopY();
		if (extraStart < 0 || inventoryTop < 0
				|| extraStart + ExpandedInventoryManager.EXTRA_SIZE > menu.slots.size()) {
			return -1;
		}
		return menu.getSlot(extraStart).isActive() ? inventoryTop : -1;
	}
}
