package com.krikbuzz.live.scoring;

import java.util.List;
import java.util.OptionalInt;

import static com.krikbuzz.live.scoring.Delivery.Kind.*;

public final class FixtureA {

	private FixtureA() {}

	public static final Innings FIRST = new Innings("demo", "first", 0, 2, OptionalInt.empty());
	public static final List<Delivery> EVENTS = List.of(
			new Delivery("demo", "first", 1, "A", "X", WIDE, 0),
			new Delivery("demo", "first", 2, "A", "X", NO_BALL, 4),
			new Delivery("demo", "first", 3, "A", "X", RUNS, 1),
			new Delivery("demo", "first", 4, "B", "X", RUNS, 0),
			new Delivery("demo", "first", 5, "B", "X", RUNS, 2),
			new Delivery("demo", "first", 6, "B", "X", WICKET, 0),
			new Delivery("demo", "first", 7, "C", "X", RUNS, 6),
			new Delivery("demo", "first", 8, "C", "X", RUNS, 0),
			new Delivery("demo", "first", 9, "A", "Y", RUNS, 4));
}
