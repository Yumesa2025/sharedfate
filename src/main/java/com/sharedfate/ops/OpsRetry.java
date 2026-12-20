package com.sharedfate.ops;

final class OpsRetry {
	private String previous;
	private long deadline;
	private int seconds;

	boolean blocked(long now) { return now < deadline; }

	boolean fail(long now, Exception error) {
		String key = error.toString();
		boolean first = !key.equals(previous);
		previous = key;
		seconds = first ? 1 : Math.min(seconds * 2, 60);
		deadline = now + seconds * 1000L;
		return first;
	}

	void success() { previous = null; }
}
