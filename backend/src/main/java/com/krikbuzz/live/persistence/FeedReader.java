package com.krikbuzz.live.persistence;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static com.krikbuzz.live.persistence.Feed.*;

@Service
public class FeedReader {
	private static final int PAGE_SIZE = 128;
	private final JdbcTemplate jdbc;

	public FeedReader(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	public long last(String id) {
		var rows = jdbc.queryForList("SELECT last_seq FROM matches WHERE match_id = ?", Long.class, id);
		if (rows.isEmpty()) {
			throw new NoSuchElementException("Unknown match");
		}
		return rows.getFirst();
	}

	// Each page is an independent, short query. The cursor bound freezes the append-only prefix.
	public List<Ball> page(String id, long since, long through) {
		if (since >= through) {
			return List.of();
		}
		var balls = jdbc.query("""
				SELECT d.*, i.ordinal, i.overs_limit, i.target
				FROM deliveries d JOIN innings i USING (match_id, innings_id)
				WHERE d.match_id = ? AND d.seq > ? AND d.seq <= ?
				ORDER BY d.seq LIMIT ?
				""", (row, index) -> {
			var d = MatchRepository.DELIVERY.mapRow(row, index);
			var round = Round.of(row.getLong("ordinal"));
			Integer target = row.getObject("target", Integer.class);
			int legal = row.getInt("legal_balls");
			var score = Totals.of(row.getInt("total_runs"), row.getInt("wickets"), legal);
			boolean ended = score.wickets() == 10 || legal / 6 == row.getInt("overs_limit")
					|| (target != null && score.runs() >= target);
			return new Ball("ball", id, d.seq(), d.inningsId(), round.game(), round.innings(),
					round.battingTeam(), round.bowlingTeam(), target, (legal - (d.legal() ? 1 : 0)) / 6 + 1,
					row.getBoolean("started_over"), d.legal() && legal % 6 == 0, d.strikerId(), d.bowlerId(),
					d.kind(), d.batRuns(), d.runs() - d.batRuns(), row.getObject("recorded_at_ms", Long.class),
					score, ended, round.result(ended, target, score.runs()));
		}, id, since, through, PAGE_SIZE);
		long cursor = since;
		for (var ball : balls) {
			if (ball.seq() != ++cursor) {
				throw new IllegalStateException("Delivery gap");
			}
		}
		if (balls.size() < PAGE_SIZE && cursor < through) {
			throw new IllegalStateException("Missing delivery tail");
		}
		return balls;
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public List<Match> matches() {
		// Locate just the latest over through the partial index, even after many games.
		return jdbc.query("""
				SELECT m.last_seq, i.*,
					(SELECT max(seq) FROM deliveries d WHERE d.match_id = m.match_id
						AND d.innings_id = i.innings_id AND started_over) AS over_start
				FROM matches m JOIN innings i ON m.match_id = i.match_id AND m.current_innings_id = i.innings_id
				ORDER BY m.match_id
				""", (row, index) -> {
			String id = row.getString("match_id");
			long last = row.getLong("last_seq");
			long from = row.getLong("over_start");
			var over = new ArrayList<Ball>();
			if (from > 0) {
				for (long cursor = from - 1; cursor < last; cursor = over.getLast().seq()) {
					over.addAll(page(id, cursor, last));
				}
			} else if (last != row.getLong("starting_seq")) {
				throw new IllegalStateException("Missing over start");
			}
			var round = Round.of(row.getLong("ordinal"));
			Ball tail = over.isEmpty() ? null : over.getLast();
			return new Match(id, last, row.getString("innings_id"), round.game(), round.innings(),
					round.battingTeam(), round.bowlingTeam(), row.getObject("target", Integer.class),
					row.getInt("overs_limit"), tail == null ? Totals.of(0, 0, 0) : tail.score(),
					tail == null ? 1 : tail.over(), tail != null && tail.completedOver(), List.copyOf(over),
					tail != null && tail.inningsEnded(), tail == null ? null : tail.result());
		});
	}
}
