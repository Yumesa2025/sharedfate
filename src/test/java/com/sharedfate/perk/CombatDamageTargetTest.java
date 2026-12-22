package com.sharedfate.perk;

import com.sharedfate.perk.effect.ConditionalEffect;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CombatDamageTargetTest {
	private static List<MethodInsnNode> calls(Class<?> owner, String method) throws IOException {
		ClassNode node = new ClassNode();
		try (var input = owner.getResourceAsStream("/" + owner.getName().replace('.', '/') + ".class")) {
			assertNotNull(input);
			new ClassReader(input).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
		}
		MethodNode body = node.methods.stream().filter(m -> m.name.equals(method)).findFirst().orElseThrow();
		return Arrays.stream(body.instructions.toArray()).filter(MethodInsnNode.class::isInstance)
				.map(MethodInsnNode.class::cast).toList();
	}

	@Test
	void 일반_피격과_무적시간_차액이_같은_차감_지점을_지난다() throws IOException {
		assertEquals(2, calls(LivingEntity.class, "hurtServer").stream()
				.filter(call -> call.name.equals("actuallyHurt") && call.owner.equals("net/minecraft/world/entity/LivingEntity"))
				.count());
		for (Class<?> owner : List.of(LivingEntity.class, Player.class)) {
			assertEquals(1, calls(owner, "actuallyHurt").stream().filter(c -> c.name.equals("setHealth")).count());
		}
	}

	@Test
	void 휩쓸기에_넘기는_10번_변수는_주_대상_피해다() throws IOException {
		var calls = calls(Player.class, "attack");
		var hit = calls.stream().filter(c -> c.name.equals("hurtOrSimulate")).findFirst().orElseThrow();
		var load = assertInstanceOf(VarInsnNode.class, hit.getPrevious());
		assertEquals(Opcodes.FLOAD, load.getOpcode());
		assertEquals(10, load.var);
		var sweep = calls.stream().filter(c -> c.name.equals("doSweepAttack")).findFirst().orElseThrow();
		for (var op = hit.getNext(); op != sweep; op = op.getNext()) {
			assertNotNull(op);
			assertFalse(op instanceof VarInsnNode v && v.var == 10 && v.getOpcode() == Opcodes.FSTORE);
		}
	}

	@Test
	void 피해_판정은_팀_수치보다_능력치에_적용한_조건을_먼저_본다() throws IOException {
		var lookups = calls(ConditionalEffect.class, "resolveCondition").stream()
				.filter(c -> c.owner.equals("java/util/Map") || c.owner.equals("com/sharedfate/team/TeamLookup"))
				.map(c -> c.name).toList();
		assertEquals(List.of("get", "stateOf"), lookups);
		assertTrue(calls(ConditionalPerkManager.class, "tick").stream().anyMatch(c -> c.name.equals("refreshPlayer")));
	}
}
