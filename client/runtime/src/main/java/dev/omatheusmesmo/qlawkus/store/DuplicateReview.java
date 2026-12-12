package dev.omatheusmesmo.qlawkus.store;

import java.util.Comparator;
import java.util.function.BiPredicate;

public final class DuplicateReview {
  public record Position(double distance, String kept, String candidate) implements Comparable<Position> {
    public static final Position START = new Position(Double.NEGATIVE_INFINITY, "", "");
    private static final Comparator<Position> ORDER = Comparator.comparingDouble(Position::distance)
        .thenComparing(Position::kept).thenComparing(Position::candidate);

    @Override
    public int compareTo(Position other) {
      return ORDER.compare(this, other);
    }
  }

  private final int limit;
  private final Position after;
  private final BiPredicate<String, String> judge;
  private int judged;
  private long deferred;
  private Position next = Position.START;

  public DuplicateReview(int limit, Position after, BiPredicate<String, String> judge) {
    if (limit < 1) throw new IllegalArgumentException("The duplicate review budget must be positive");
    this.limit = limit;
    this.after = after;
    this.judge = judge;
  }

  public static DuplicateReview unlimited(BiPredicate<String, String> judge) {
    return new DuplicateReview(Integer.MAX_VALUE, Position.START, judge);
  }

  public int limit() { return limit; }
  public Position after() { return after; }
  public Position next() { return next; }
  public int judged() { return judged; }
  public long deferred() { return deferred; }

  public boolean sameFact(String kept, String candidate) {
    if (judged >= limit) {
      deferred++;
      return false;
    }
    judged++;
    return judge.test(kept, candidate);
  }

  public void finishPage(Position last, long remaining) {
    deferred = remaining;
    if (remaining > 0) next = last;
  }
}
