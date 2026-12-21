package com.sharedfate.ops;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.annotations.SerializedName;
import com.sharedfate.SharedFateMod;
import com.sharedfate.team.TeamCreationSettings;
import com.sharedfate.team.TeamState;

import java.util.List;

/** 라이브에 알리는 설정 표를 배정 검사와 결과 작성에도 쓴다. */
record OpsOptions(String key, String type, @SerializedName("default") JsonPrimitive initial,
		Integer min, Integer max, List<Integer> choices, String label_ko, String desc_ko) {
	static TeamCreationSettings defaults(double health) {
		// 0.5는 올린 뒤 배정에서 허용하는 정수 범위로 접는다.
		int normalized = Math.clamp(Math.round(health), TeamCreationSettings.MIN_MAX_HEALTH, TeamCreationSettings.MAX_MAX_HEALTH);
		if (normalized != health)
			SharedFateMod.LOGGER.warn("[OPS] sharedMaxHealth {}을 회차 기본 최대 체력 {}으로 조정했습니다.", health, normalized);
		return TeamCreationSettings.defaults(normalized).withDragonTrials(true);
	}

	private static OpsOptions flag(String key, boolean value, String label, String description) {
		return new OpsOptions(key, "bool", new JsonPrimitive(value), null, null, null, label, description);
	}

	private static OpsOptions number(String key, int value, int min, int max, String label, String description) {
		return new OpsOptions(key, "int", new JsonPrimitive(value), min, max, null, label, description);
	}

	static List<OpsOptions> table(TeamCreationSettings s) {
		return List.of(
				flag("perks", s.perksEnabled(), "증강", "레벨이 오르면 팀 증강을 고릅니다."),
				number("max_health", (int) s.maxHealth(), TeamCreationSettings.MIN_MAX_HEALTH, TeamCreationSettings.MAX_MAX_HEALTH,
						"공유 최대 체력", "하트 한 칸은 체력 2입니다."),
				flag("dragon_trials", s.dragonTrialsEnabled(), "드래곤 시련", "끄면 일반 드래곤과 싸웁니다."),
				flag("difficulty_escalation", s.difficultyEscalationEnabled(), "난이도 상승", "시간이 지날수록 적이 강해집니다."),
				number("position_swap_minutes", s.swapIntervalMinutes(), TeamCreationSettings.SWAP_DISABLED,
						TeamState.PositionSwapLimits.MAX_MINUTES, "위치 교환", "팀원끼리 위치를 바꾸는 주기입니다(분). 0이면 끔"),
				number("reroll_count", s.rerollCount(), TeamCreationSettings.MIN_REROLL_COUNT,
						TeamCreationSettings.MAX_REROLL_COUNT, "다시 뽑기", "한 회차에 팀이 증강 후보를 다시 뽑을 수 있는 횟수입니다."),
				flag("damage_alert", s.damageAlertEnabled(), "피격 알림", "팀원이 피해를 받으면 알립니다."),
				flag("death_alert", s.deathAlertEnabled(), "사망 알림", "팀원이 사망하면 알립니다."));
	}

	static JsonObject values(TeamCreationSettings settings) {
		var result = new JsonObject();
		for (var option : table(settings)) result.add(option.key, option.initial);
		return result;
	}

	private boolean accepts(JsonElement value) {
		if (!value.isJsonPrimitive()) return false;
		var p = value.getAsJsonPrimitive();
		if ("bool".equals(type)) return p.isBoolean();
		if (!p.isNumber() || !p.getAsString().matches("-?[0-9]+")) return false;
		try {
			int n = Integer.parseInt(p.getAsString());
			return n >= min && n <= max && (!key.equals("position_swap_minutes")
					|| n == TeamCreationSettings.SWAP_DISABLED || n >= TeamState.PositionSwapLimits.MIN_MINUTES);
		} catch (NumberFormatException overflow) {
			return false;
		}
	}

	static TeamCreationSettings resolve(List<OpsOptions> table, JsonObject input) {
		var values = new JsonObject();
		for (var option : table) values.add(option.key, option.initial);
		for (var entry : input.entrySet()) {
			var key = entry.getKey();
			var option = table.stream().filter(row -> row.key.equals(key)).findFirst()
					.orElseThrow(() -> new IllegalArgumentException("알 수 없는 회차 옵션입니다."));
			if (!option.accepts(entry.getValue())) throw new IllegalArgumentException(key + "의 형식이나 범위가 잘못됐습니다.");
			values.add(key, entry.getValue());
		}
		return new TeamCreationSettings(values.get("perks").getAsBoolean(), values.get("damage_alert").getAsBoolean(),
				values.get("death_alert").getAsBoolean(), values.get("difficulty_escalation").getAsBoolean(),
				values.get("dragon_trials").getAsBoolean(), values.get("max_health").getAsFloat(),
				values.get("position_swap_minutes").getAsInt(), values.get("reroll_count").getAsInt());
	}
}
