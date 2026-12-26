package com.krikbuzz.live.persistence;

import java.util.List;

import com.krikbuzz.live.scoring.Score;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class PredictionSettlement {
	static final List<String> BUCKETS = List.of("0-5", "6-10", "11+");
	private final JdbcTemplate jdbc;

	PredictionSettlement(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	static int points(int runs, String pick) {
		int actual = runs <= 5 ? 0 : runs <= 10 ? 1 : 2;
		return switch (Math.abs(actual - BUCKETS.indexOf(pick))) {
			case 0 -> 10;
			case 1 -> 3;
			default -> 0;
		};
	}

	// Called once inside append, after the deciding delivery has been inserted.
	void resolve(Score score, long occurrence) {
		String id = score.innings().matchId();
		var over = score.latestOver().orElseThrow();
		int runs = over.runs();
		jdbc.update("""
				WITH awards AS (
				    UPDATE predictions SET status='scored', resolved_seq=?, runs=?,
				        points=CASE bucket WHEN '0-5' THEN ? WHEN '6-10' THEN ? ELSE ? END
				    WHERE match_id=? AND occurrence=? AND over_number=? AND status='pending'
				    RETURNING match_id, user_id, points
				)
				INSERT INTO prediction_totals SELECT * FROM awards
				ON CONFLICT (match_id, user_id) DO UPDATE
				SET points=prediction_totals.points + excluded.points
				""", score.seq(), runs, points(runs, "0-5"), points(runs, "6-10"), points(runs, "11+"),
				id, occurrence, over.number());
		if (score.ended()) {
			jdbc.update("""
					UPDATE predictions SET status='void', resolved_seq=?
					WHERE match_id=? AND occurrence=? AND over_number>? AND status='pending'
					""", score.seq(), id, occurrence, over.number());
		}
	}
}
