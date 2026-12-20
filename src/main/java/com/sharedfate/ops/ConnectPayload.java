package com.sharedfate.ops;

import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

record ConnectPayload(String server) implements CustomPacketPayload {
	static final Type<ConnectPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("bungeecord", "main"));

	static void register() {
		PayloadTypeRegistry.clientboundPlay().register(TYPE, StreamCodec.of(ConnectPayload::write, ConnectPayload::read));
	}

	private static void write(RegistryFriendlyByteBuf buf, ConnectPayload payload) {
		try (var out = new ByteBufOutputStream(buf)) {
			payload.writeTo(out);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	void writeTo(java.io.DataOutput out) throws IOException {
		out.writeUTF("Connect");
		out.writeUTF(server);
	}

	private static ConnectPayload read(RegistryFriendlyByteBuf buf) {
		try (var in = new ByteBufInputStream(buf)) {
			if (!"Connect".equals(in.readUTF())) throw new IOException("복귀 메시지 형식 오류");
			return new ConnectPayload(in.readUTF());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	@Override public Type<ConnectPayload> type() { return TYPE; }
}
