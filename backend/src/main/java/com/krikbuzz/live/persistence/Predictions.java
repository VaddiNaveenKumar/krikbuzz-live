package com.krikbuzz.live.persistence;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Predictions {
	public record Target(long game, int innings, long occurrence, int over, long seq) {}
	public record Pick(long game, int innings, long occurrence, int over, String bucket, String status,
			Integer runs, Integer points, Long resolvedSeq) {}
	public record Entry(long rank, long userId, String name, long points) {}
	public record Board(long seq, List<Entry> leaders) {}
	public record State(Target target, List<Pick> pending, List<Pick> latest, Entry standing) {}

	public static class Conflict extends RuntimeException {
		Conflict(String code) {
			super(code);
		}
	}

	private final JdbcTemplate jdbc;
	private final MatchRepository repository;
	private final MatchService matches;

	Predictions(JdbcTemplate jdbc, MatchRepository repository, MatchService matches) {
		this.jdbc = jdbc;
		this.repository = repository;
		this.matches = matches;
	}

	private Target window(String id, boolean lock) {
		var cursor = repository.cursor(id, lock);
		var score = matches.rebuild(id, cursor);
		long occurrence = repository.ordinal(id, cursor.inningsId());
		int started = score.latestOver().map(over -> over.number()).orElse(0);
		if (score.ended() || started == score.innings().oversLimit()) {
			occurrence = Math.incrementExact(occurrence);
			started = 0;
		}
		var round = Feed.Round.of(occurrence);
		return new Target(round.game(), round.innings(), occurrence, started + 1, cursor.lastSeq());
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public Target target(String id) {
		return window(id, false);
	}

	@Transactional
	public Pick submit(String id, long fan, int innings, int over, String bucket, Long expected) {
		if (innings < 1 || innings > 2 || over < 1 || !PredictionSettlement.BUCKETS.contains(bucket)) {
			throw new IllegalArgumentException();
		}
		var target = window(id, true);
		if (expected != null && expected != target.occurrence()) throw new Conflict("stale_occurrence");
		if (innings != target.innings()) throw new Conflict("wrong_innings");
		if (over < target.over()) throw new Conflict("already_started");
		if (over > target.over()) throw new Conflict("outside_window");
		int inserted = jdbc.update("""
				INSERT INTO predictions (match_id, occurrence, over_number, user_id, bucket)
				VALUES (?, ?, ?, ?, ?) ON CONFLICT (match_id, occurrence, over_number, user_id) DO NOTHING
				""", id, target.occurrence(), over, fan, bucket);
		if (inserted == 0) throw new Conflict("duplicate_pick");
		return new Pick(target.game(), innings, target.occurrence(), over, bucket, "pending", null, null, null);
	}

	private static final RowMapper<Pick> PICK = (row, index) -> {
		long occurrence = row.getLong("occurrence");
		var round = Feed.Round.of(occurrence);
		return new Pick(round.game(), round.innings(), occurrence, row.getInt("over_number"),
				row.getString("bucket"), row.getString("status"), row.getObject("runs", Integer.class),
				row.getObject("points", Integer.class), row.getObject("resolved_seq", Long.class));
	};

	private static final RowMapper<Entry> ENTRY = (row, index) -> new Entry(row.getLong("rank"),
			row.getLong("user_id"), row.getString("name"), row.getLong("points"));

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public State mine(String id, long fan) {
		var target = window(id, false);
		var pending = jdbc.query("""
				SELECT * FROM predictions WHERE match_id=? AND user_id=? AND status='pending'
				ORDER BY occurrence, over_number LIMIT 2
				""", PICK, id, fan);
		// A winning event can score one pick and void the next at the same sequence.
		var latest = jdbc.query("""
				SELECT * FROM predictions WHERE match_id=? AND user_id=? AND resolved_seq IS NOT NULL
				ORDER BY resolved_seq DESC FETCH FIRST 1 ROW WITH TIES
				""", PICK, id, fan);
		var standing = jdbc.query("""
				SELECT t.user_id, u.name, t.points, 1 + (SELECT count(*) FROM prediction_totals b
				    WHERE b.match_id=t.match_id AND b.points>t.points) AS rank
				FROM prediction_totals t JOIN users u ON t.user_id=u.id
				WHERE t.match_id=? AND t.user_id=?
				""", ENTRY, id, fan);
		return new State(target, pending, latest, standing.isEmpty() ? null : standing.getFirst());
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public Board leaderboard(String id) {
		long seq = repository.cursor(id, false).lastSeq();
		return new Board(seq, jdbc.query("""
				SELECT rank() OVER (ORDER BY points DESC) AS rank, user_id, name, points
				FROM (SELECT user_id, points FROM prediction_totals WHERE match_id=?
				    ORDER BY points DESC, user_id LIMIT 20) top_fans JOIN users ON users.id=user_id
				ORDER BY points DESC, user_id
				""", ENTRY, id));
	}
}
