package com.krikbuzz.live.persistence;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.OptionalInt;

import com.krikbuzz.live.scoring.Delivery;
import com.krikbuzz.live.scoring.Innings;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
class MatchRepository {

	record Cursor(String inningsId, long lastSeq) {}

	private static final RowMapper<Delivery> DELIVERY = (row, index) -> new Delivery(
			row.getString("match_id"), row.getString("innings_id"), row.getLong("seq"),
			row.getString("striker_id"), row.getString("bowler_id"),
			Delivery.Kind.valueOf(row.getString("outcome")), row.getInt("bat_runs"));

	private final JdbcTemplate jdbc;

	MatchRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	void createMatch(Innings first) {
		checkWrite(jdbc.update("INSERT INTO matches (match_id, current_innings_id) VALUES (?, ?)",
				first.matchId(), first.inningsId()));
	}

	void insertInnings(Innings innings) {
		checkWrite(jdbc.update("""
				INSERT INTO innings (match_id, innings_id, starting_seq, overs_limit, target)
				VALUES (?, ?, ?, ?, ?)
				""", innings.matchId(), innings.inningsId(), innings.startingSeq(), innings.oversLimit(),
				innings.target().isPresent() ? innings.target().getAsInt() : null));
	}

	Cursor cursor(String matchId, boolean lock) {
		String sql = "SELECT current_innings_id, last_seq FROM matches WHERE match_id = ?";
		var rows = jdbc.query(lock ? sql + " FOR UPDATE" : sql,
				(row, index) -> new Cursor(row.getString("current_innings_id"), row.getLong("last_seq")), matchId);
		if (rows.isEmpty()) {
			throw new NoSuchElementException("Unknown match " + matchId);
		}
		return rows.getFirst();
	}

	Innings innings(String matchId, String inningsId) {
		return jdbc.queryForObject("""
				SELECT starting_seq, overs_limit, target FROM innings WHERE match_id = ? AND innings_id = ?
				""", (row, index) -> {
			Integer target = row.getObject("target", Integer.class);
			return new Innings(matchId, inningsId, row.getLong("starting_seq"), row.getInt("overs_limit"),
					target == null ? OptionalInt.empty() : OptionalInt.of(target));
		}, matchId, inningsId);
	}

	List<Delivery> inningsDeliveries(String matchId, String inningsId) {
		return jdbc.query("""
				SELECT * FROM deliveries WHERE match_id = ? AND innings_id = ? ORDER BY seq ASC
				""", DELIVERY, matchId, inningsId);
	}

	List<Delivery> since(String matchId, long since) {
		return jdbc.query("""
				SELECT * FROM deliveries WHERE match_id = ? AND seq > ? ORDER BY seq ASC
				""", DELIVERY, matchId, since);
	}

	void insertDelivery(Delivery ball) {
		checkWrite(jdbc.update("""
				INSERT INTO deliveries (match_id, innings_id, seq, striker_id, bowler_id, outcome, bat_runs)
				VALUES (?, ?, ?, ?, ?, ?, ?)
				""", ball.matchId(), ball.inningsId(), ball.seq(), ball.strikerId(), ball.bowlerId(),
				ball.kind().name(), ball.batRuns()));
	}

	void advance(String matchId, long seq) {
		checkWrite(jdbc.update("UPDATE matches SET last_seq = ? WHERE match_id = ?", seq, matchId));
	}

	void switchInnings(Innings next) {
		checkWrite(jdbc.update("UPDATE matches SET current_innings_id = ? WHERE match_id = ?",
				next.inningsId(), next.matchId()));
	}

	private static void checkWrite(int rows) {
		if (rows != 1) {
			throw new IllegalStateException("Expected one changed row, got " + rows);
		}
	}
}
