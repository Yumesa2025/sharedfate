package com.sharedfate.ops;

import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import com.sharedfate.SharedFateMod;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import static com.sharedfate.ops.OpsConfig.JSON;
import static java.nio.file.StandardCopyOption.*;

final class OpsFiles {
	record Assignment(String id, long created, List<UUID> members) {}

	final Path inbox, results, status, counter;
	private final OpsConfig config;

	OpsFiles(Path root, OpsConfig config) {
		this.config = config;
		counter = root.resolve("sharedfate-ops-number.json");
		inbox = root.resolve(config.assignDir).normalize();
		results = root.resolve(config.resultDir).normalize();
		status = root.resolve(config.statusFile).normalize();
	}

	OpsRun newRun(Assignment assignment, int current, long now) throws IOException {
		var run = new OpsRun(assignment, current == Integer.MAX_VALUE ? current : current + 1, now);
		run.resultNumber = nextNumber();
		return run;
	}

	int nextNumber() throws IOException {
		if (Files.notExists(counter)) return 1;
		try {
			int last = Integer.parseInt(Files.readString(counter).trim());
			if (last > 0 && last < Integer.MAX_VALUE) return last + 1;
		} catch (NumberFormatException e) {
			throw new IOException("운영 회차 번호를 읽지 못했습니다.", e);
		}
		throw new IOException("운영 회차 번호 범위 오류");
	}

	void commitNumber(OpsRun run) throws IOException {
		// 시작 체크포인트를 먼저 쓰므로 복구 때도 같은 번호로 재시도할 수 있다.
		if (run.startedAt != null && run.resultNumber > 0) write(counter, run.resultNumber, false);
	}

	void prepare() throws IOException {
		for (Path path : List.of(inbox, results, status.getParent())) {
			if (!Files.isDirectory(path)) throw new NoSuchFileException(path.toString());
		}
		for (String child : List.of("claimed", "done", "rejected")) {
			Files.createDirectories(inbox.resolve(child));
		}
	}

	static void write(Path path, Object data, boolean once) throws IOException {
		if (once && !Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
			throw new FileAlreadyExistsException(path.toString());
		}
		Path tmp = path.resolveSibling("." + path.getFileName() + ".tmp");
		try (var channel = FileChannel.open(tmp, StandardOpenOption.WRITE, StandardOpenOption.CREATE,
				StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
			var bytes = StandardCharsets.UTF_8.encode(JSON.toJson(data));
			while (bytes.hasRemaining()) channel.write(bytes);
			channel.force(true);
		}
		if (once) Files.move(tmp, path, ATOMIC_MOVE);
		else Files.move(tmp, path, ATOMIC_MOVE, REPLACE_EXISTING);
	}

	private static String string(JsonElement value) {
		if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
			throw new IllegalArgumentException("문자열 형식 오류");
		return value.getAsString();
	}

	Assignment parse(Path path, int max) throws IOException {
		String text = Files.readString(path);
		if (text.startsWith("\uFEFF")) throw new IllegalArgumentException("BOM 형식 오류");
		JsonObject json = JSON.fromJson(text, JsonObject.class);
		if (json == null || !"1".equals(String.valueOf(json.get("schema_version"))))
			throw new IllegalArgumentException("schema_version 오류");
		String id = string(json.get("run_id"));
		if (!id.matches("[A-Za-z0-9_-]{1,64}") || !path.getFileName().toString().equals(id + ".json"))
			throw new IllegalArgumentException("run_id 오류");
		if (!config.instance.equals(string(json.get("instance"))))
			throw new IllegalArgumentException("instance 불일치");
		String created = string(json.get("created_at"));
		if (!created.endsWith("Z")) throw new IllegalArgumentException("created_at UTC 형식 오류");
		Instant time = OffsetDateTime.parse(created).toInstant();
		if (!json.has("members") || !json.get("members").isJsonArray())
			throw new IllegalArgumentException("members 형식 오류");
		var array = json.getAsJsonArray("members");
		if (array.isEmpty() || array.size() > Math.min(3, max))
			throw new IllegalArgumentException("인원 범위 오류");
		Set<UUID> members = new LinkedHashSet<>();
		for (var entry : array) {
			String raw = string(entry);
			UUID uuid = UUID.fromString(raw);
			if (!uuid.toString().equalsIgnoreCase(raw) || !members.add(uuid))
				throw new IllegalArgumentException("UUID 형식 오류 또는 중복");
		}
		return new Assignment(id, time.toEpochMilli(), List.copyOf(members));
	}

	private static List<Path> candidates(Path dir) throws IOException {
		try (var paths = Files.list(dir)) {
			return paths.filter(p -> !p.getFileName().toString().startsWith(".")
					&& p.getFileName().toString().endsWith(".json")
					&& Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)).sorted().toList();
		}
	}

	Assignment claimed() throws IOException {
		var paths = candidates(inbox.resolve("claimed"));
		if (paths.size() > 1) throw new IOException("처리 중인 배정이 여러 개입니다.");
		return paths.isEmpty() ? null : parse(paths.getFirst(), 3);
	}

	boolean hasPending() throws IOException {
		return !candidates(inbox).isEmpty();
	}

	Assignment poll(long now, int max, boolean whitelist) throws IOException {
		if (!whitelist) return null;
		Assignment first = null;
		for (Path path : candidates(inbox)) {
			try {
				Assignment a = parse(path, max);
				for (Path dir : List.of(inbox.resolve("claimed"), inbox.resolve("done"),
						inbox.resolve("rejected"), results)) {
					if (!Files.notExists(dir.resolve(path.getFileName())))
						throw new IllegalArgumentException("이미 쓴 run_id");
				}
				if (a.created < now - config.assignMaxAgeSeconds * 1000L)
					throw new IllegalArgumentException("배정 기한 초과: created_at 이후 " + config.assignMaxAgeSeconds + "초 경과");
				if (first == null || a.created < first.created) first = a;
			} catch (RuntimeException | java.nio.charset.MalformedInputException e) {
				reject(path, String.valueOf(e.getMessage()).replaceAll("\\R", " "));
			}
		}
		if (first != null) {
			Path file = inbox.resolve(first.id + ".json");
			Files.move(file, inbox.resolve("claimed").resolve(file.getFileName()), ATOMIC_MOVE);
		}
		return first;
	}

	private void reject(Path path, String reason) throws IOException {
		SharedFateMod.LOGGER.error("배정 거절 {}: {}", path, reason);
		Path dest = inbox.resolve("rejected").resolve(path.getFileName());
		// 같은 이름의 거절 기록도 지우지 않는다.
		if (Files.exists(dest)) dest = dest.resolveSibling(UUID.randomUUID() + "-" + path.getFileName());
		Files.move(path, dest, ATOMIC_MOVE);
		Files.writeString(dest.resolveSibling(dest.getFileName() + ".reason.txt"), reason + "\n");
	}

	void done(String id) throws IOException {
		Path source = inbox.resolve("claimed").resolve(id + ".json");
		Path dest = inbox.resolve("done").resolve(source.getFileName());
		if (Files.exists(dest) && Files.notExists(source)) return;
		if (Files.exists(dest)) throw new FileAlreadyExistsException(dest.toString());
		Files.move(source, dest, ATOMIC_MOVE);
	}
}
