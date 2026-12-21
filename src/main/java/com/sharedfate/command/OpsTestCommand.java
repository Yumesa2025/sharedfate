package com.sharedfate.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.sharedfate.ops.OpsServer;
import java.util.UUID;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;

final class OpsTestCommand {
	private OpsTestCommand() {}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal("opstest")
				.requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_OWNERS))
				.then(Commands.literal("clear")
						.executes(ctx -> clear(ctx.getSource(), null))
						.then(Commands.argument("player", EntityArgument.player())
								.executes(ctx -> clear(ctx.getSource(), EntityArgument.getPlayer(ctx, "player").getUUID()))));
	}

	private static int clear(CommandSourceStack source, UUID killer) {
		String error = OpsServer.testClear(source.getServer(), killer);
		if (error != null) {
			source.sendFailure(Component.literal(error));
			return 0;
		}
		source.sendSuccess(() -> Component.literal("시험 명령으로 승리(clear)를 판정했습니다."), true);
		return 1;
	}
}
