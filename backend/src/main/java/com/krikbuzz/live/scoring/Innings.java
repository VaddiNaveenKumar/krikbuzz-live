package com.krikbuzz.live.scoring;

import java.util.Objects;
import java.util.OptionalInt;

public record Innings(String matchId, String inningsId, long startingSeq, int oversLimit, OptionalInt target) {

	public Innings {
		Objects.requireNonNull(target);
		if (matchId.isBlank() || inningsId.isBlank()) {
			throw new IllegalArgumentException("Match and innings IDs are required");
		}
		if (startingSeq < 0 || oversLimit <= 0 || (target.isPresent() && target.getAsInt() <= 0)) {
			throw new IllegalArgumentException("Expected nonnegative cursor and positive overs limit and target");
		}
	}
}
