package com.sharedfate.ops;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonElement;
import com.sharedfate.SharedFateMod;
import com.sharedfate.team.TeamCreationSettings;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.util.*;
import static com.sharedfate.ops.OpsConfig.JSON;
import static java.nio.file.StandardCopyOption.*;

final class OpsFiles {
	// 운영 모드 파티 상한. 새 배정에는 maxTeamSize가 더 작으면 그 값을 적용한다.
	private static final int MAX_PARTY = 4;

	record Assignment(String id, long created, List<UUID> members, TeamCreationSettings options) {}

	final Path inbox, results, status, counter;
	private final OpsConfig config;

	final List<OpsOptions> runOptions;
	final TeamCreationSettings defaults;

	OpsFiles(Path root, OpsConfig config, double health) {
		defaults = OpsOptions.defaults(health);
		runOptions = OpsOptions.table(defaults);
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
		// 이전 시도에서 남은 임시 파일도 같은 권한으로 공개한다.
		ensureGroupRead(tmp);
		if (once) Files.move(tmp, path, ATOMIC_MOVE);
		else Files.move(tmp, path, ATOMIC_MOVE, REPLACE_EXISTING);
	}

	static Set<PosixFilePermission> withGroupRead(Set<PosixFilePermission> permissions) {
		var updated = EnumSet.noneOf(PosixFilePermission.class);
		updated.addAll(permissions);
		updated.add(PosixFilePermission.GROUP_READ);
		return updated;
	}

	private static void ensureGroupRead(Path tmp) {
		try {
			var view = Files.getFileAttributeView(tmp, PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
			if (view == null) return;
			var permissions = view.readAttributes().permissions();
			if (!permissions.contains(PosixFilePermission.GROUP_READ)) {
				view.setPermissions(withGroupRead(permissions));
			}
		} catch (UnsupportedOperationException ignored) {
			// 파일 시스템에서 POSIX 권한을 지원하지 않는다.
		} catch (IOException e) {
			SharedFateMod.LOGGER.warn("[OPS] 임시 파일에 그룹 읽기 권한을 추가하지 못했습니다: {}", tmp, e);
		}
	}

	private record Reason(int schema_version, String run_id, String file, String code, String message,
			String rejected_at) {}

	private static final class Rejection extends IllegalArgumentException {
		final String code;

		Rejection(String code, String message) {
			super(message);
			this.code = code;
		}
	}

	private static String string(JsonElement value) {
		return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
				? value.getAsString() : null;
	}

	private static JsonObject read(Path path) throws IOException {
		try {
			String text = Files.readString(path);
			if (!text.startsWith("\uFEFF")) {
				JsonObject json = JSON.fromJson(text, JsonObject.class);
				if (json != null) return json;
			}
		} catch (JsonParseException | java.nio.charset.MalformedInputException e) {
			// 읽기 권한 등 입출력 오류는 거절하지 않고 다음에 다시 시도한다.
		}
		throw new Rejection("parse_error", "배정 파일은 BOM 없는 UTF-8 JSON 객체여야 합니다.");
	}

	private Assignment parse(Path path, JsonObject json, int max) {
		var schema = json.get("schema_version");
		if (schema == null || !schema.isJsonPrimitive() || !schema.getAsJsonPrimitive().isNumber()
				|| !schema.getAsString().matches("-?[0-9]+"))
			throw new Rejection("parse_error", "schema_version은 정수여야 합니다.");
		if (!"1".equals(schema.getAsString()) && !"2".equals(schema.getAsString()))
			throw new Rejection("schema_version", "지원하지 않는 schema_version입니다.");
		String id = string(json.get("run_id"));
		if (id == null) throw new Rejection("parse_error", "run_id는 문자열이어야 합니다.");
		if (!id.matches("[A-Za-z0-9_-]{1,64}"))
			throw new Rejection("bad_run_id", "run_id 형식이 잘못됐습니다.");
		if (!path.getFileName().toString().equals(id + ".json"))
			throw new Rejection("run_id_mismatch", "run_id가 파일 이름과 다릅니다.");
		String instance = string(json.get("instance"));
		if (instance == null) throw new Rejection("parse_error", "instance는 문자열이어야 합니다.");
		if (!config.instance.equals(instance))
			throw new Rejection("instance_mismatch", "instance가 서버 설정과 다릅니다.");
		String created = string(json.get("created_at"));
		long time;
		try {
			if (created == null || !created.endsWith("Z")) throw new DateTimeException("UTC");
			time = OffsetDateTime.parse(created).toInstant().toEpochMilli();
		} catch (DateTimeException | ArithmeticException e) {
			throw new Rejection("parse_error", "created_at은 Z로 끝나는 UTC 시각이어야 합니다.");
		}
		if (!json.has("members") || !json.get("members").isJsonArray())
			throw new Rejection("parse_error", "members는 배열이어야 합니다.");
		var array = json.getAsJsonArray("members");
		Set<UUID> members = new LinkedHashSet<>();
		for (var entry : array) {
			String raw = string(entry);
			if (raw == null || !raw.matches("(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))
				throw new Rejection("bad_member", "배정 명단에 잘못된 UUID가 있습니다.");
			UUID member = UUID.fromString(raw);
			if (!members.add(member))
				throw new Rejection("bad_member", "배정 명단에 중복된 UUID가 있습니다.");
		}
		if (members.isEmpty() || members.size() > Math.min(MAX_PARTY, max))
			throw new Rejection("member_count", "배정 인원이 허용 범위를 벗어났습니다.");
		TeamCreationSettings options = defaults;
		if (json.has("options")) {
			if (!"2".equals(schema.getAsString()) || !json.get("options").isJsonObject())
				throw new Rejection("bad_options", "options는 배정 버전 2에서만 쓸 수 있는 객체입니다.");
			try {
				options = OpsOptions.resolve(runOptions, json.getAsJsonObject("options"));
			} catch (IllegalArgumentException error) {
				throw new Rejection("bad_options", error.getMessage());
			}
		}
		return new Assignment(id, time, List.copyOf(members), options);
	}

	private final Set<Path> warnedWithdrawals = new HashSet<>();

	private void warnOnce(Path path, String message) {
		if (warnedWithdrawals.add(path)) SharedFateMod.LOGGER.warn("[OPS] 철회 {}: {}", path, message);
	}

	private void archiveWithdrawal(Path path) throws IOException {
		Path done = path.getParent().resolve("done");
		if (Files.notExists(done)) {
			Files.createDirectory(done);
		}
		var view = Files.getFileAttributeView(done, PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
		if (view != null) {
			var permissions = view.readAttributes().permissions();
			if (permissions.addAll(EnumSet.of(PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE,
					PosixFilePermission.GROUP_EXECUTE))) view.setPermissions(permissions);
		}
		Path dest = done.resolve(path.getFileName());
		if (Files.exists(dest)) dest = dest.resolveSibling(UUID.randomUUID() + "-" + path.getFileName());
		Files.move(path, dest, ATOMIC_MOVE);
		warnedWithdrawals.remove(path);
	}

	void pollWithdrawals(OpsRun run, String version, Clock clock) {
		Path dir = inbox.resolve("withdrawn");
		try {
			if (!Files.isDirectory(dir)) return;
			if (run != null && run.startedAt == null) {
				Path path = dir.resolve(run.id() + ".json");
				if (candidate(path)) withdrawal(path, run, version, clock);
				return;
			}
			var paths = candidates(dir);
			warnedWithdrawals.retainAll(new HashSet<>(paths));
			for (Path path : paths) withdrawal(path, run, version, clock);
		} catch (IOException | java.io.UncheckedIOException e) {
			warnOnce(dir, e.toString());
		}
	}

	private void withdrawal(Path path, OpsRun run, String version, Clock clock) {
		try {
			var json = read(path);
			String id = string(json.get("run_id"));
			if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}") || !path.getFileName().toString().equals(id + ".json")) {
				warnOnce(path, "run_id 누락 또는 파일 이름 불일치");
				return;
			}
			if (!config.instance.equals(string(json.get("instance")))) {
				warnOnce(path, "instance 불일치");
				return;
			}
			String reason = string(json.get("reason"));
			if (run != null && run.id().equals(id)) {
				if (run.startedAt == null && run.result == null) {
					run.cancel(config.instance, version, clock.millis(), "withdrawn");
					SharedFateMod.LOGGER.info("[OPS] 배정 철회 {}: {}", id, reason);
					// 결과를 공개하기 전에는 재시작에 대비해 철회 원본을 남긴다.
					return;
				}
				if (run.result == null || !"withdrawn".equals(run.result.cancel_reason()))
					warnOnce(path, "이미 시작하거나 끝난 게임: " + reason);
			} else {
				Path name = path.getFileName();
				if (!Files.exists(results.resolve(name)) && !Files.exists(inbox.resolve("done").resolve(name))
						&& !Files.exists(inbox.resolve("rejected").resolve(name))) {
					warnOnce(path, "아직 받지 않은 배정");
					return;
				}
				SharedFateMod.LOGGER.info("[OPS] 처리된 배정의 철회 {}: {}", id, reason);
			}
			archiveWithdrawal(path);
		} catch (Rejection | IOException e) {
			warnOnce(path, e.toString());
		}
	}

	private static boolean candidate(Path path) {
		String name = path.getFileName().toString();
		return !name.startsWith(".") && name.endsWith(".json") && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
	}

	private static List<Path> candidates(Path dir) throws IOException {
		try (var paths = Files.list(dir)) {
			return paths.filter(OpsFiles::candidate).sorted().toList();
		}
	}

	Assignment claimed() throws IOException {
		var paths = candidates(inbox.resolve("claimed"));
		if (paths.size() > 1) throw new IOException("처리 중인 배정이 여러 개입니다.");
		return paths.isEmpty() ? null : parse(paths.getFirst(), read(paths.getFirst()), MAX_PARTY);
	}

	boolean hasPending() throws IOException {
		return !candidates(inbox).isEmpty();
	}

	Assignment poll(long now, int max, boolean whitelist) throws IOException {
		if (!whitelist) return null;
		Assignment first = null;
		for (Path path : candidates(inbox)) {
			JsonObject json = null;
			try {
				json = read(path);
				Assignment a = parse(path, json, max);
				for (Path dir : List.of(inbox.resolve("claimed"), inbox.resolve("done"),
						inbox.resolve("rejected"), results)) {
					if (!Files.notExists(dir.resolve(path.getFileName())))
						throw new Rejection("duplicate_run_id", "이미 사용한 run_id입니다.");
				}
				if (a.created < now - config.assignMaxAgeSeconds * 1000L)
					throw new Rejection("expired", "created_at이 " + config.assignMaxAgeSeconds + "초보다 오래됐습니다.");
				if (first == null || a.created < first.created) first = a;
			} catch (Rejection e) {
				reject(path, json == null ? null : string(json.get("run_id")), e, now);
			}
		}
		if (first != null) {
			Path file = inbox.resolve(first.id + ".json");
			Files.move(file, inbox.resolve("claimed").resolve(file.getFileName()), ATOMIC_MOVE);
		}
		return first;
	}

	private void reject(Path path, String id, Rejection error, long now) throws IOException {
		SharedFateMod.LOGGER.error("배정 거절 {}: {}", path, error.getMessage());
		String name = path.getFileName().toString();
		if (id == null && name.endsWith(".json") && name.length() > 5)
			id = name.substring(0, name.length() - 5);
		Path dest = inbox.resolve("rejected").resolve(path.getFileName());
		// 같은 이름의 거절 기록도 지우지 않는다.
		if (Files.exists(dest)) dest = dest.resolveSibling(UUID.randomUUID() + "-" + path.getFileName());
		String file = dest.getFileName().toString();
		// 지난 시도에서 사유만 남았다면 새 사유로 교체한 뒤 원본을 공개한다.
		write(dest.resolveSibling(file + ".reason.json"),
				new Reason(1, id, file, error.code, error.getMessage(), OpsRun.timestamp(now)), false);
		Files.move(path, dest, ATOMIC_MOVE);
	}

	void done(String id) throws IOException {
		Path source = inbox.resolve("claimed").resolve(id + ".json");
		Path dest = inbox.resolve("done").resolve(source.getFileName());
		if (Files.exists(dest) && Files.notExists(source)) return;
		if (Files.exists(dest)) throw new FileAlreadyExistsException(dest.toString());
		Files.move(source, dest, ATOMIC_MOVE);
	}
}
