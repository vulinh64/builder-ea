package lab.ea;

import java.util.Random;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/// [BoxedBuilderVsConstructorBenchmark] with inputs that can be inside or outside the `Integer`
/// cache range (-128..127).
///
/// With `MIXED` inputs, `Integer.valueOf` takes both of its paths, so each box is either a cached
/// object or a new one. The question is whether C2 can still remove the new ones.
///
/// Expected `gc.alloc.rate.norm` for boxes that are not removed (`Integer` is 16 B): `INSIDE` 0 B,
/// `OUTSIDE` 48 B, `MIXED` 24 B (exactly half of each component's values are outside the cache).
/// The record and the builder are 24 B each on top of that.
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(
    value = 2,
    jvmArgsAppend = {"-Xms1g", "-Xmx1g"})
@State(Scope.Thread)
public class MixedCacheBuilderVsConstructorBenchmark {

  /// Where the input values lie relative to the `Integer` cache.
  public enum Inputs {
    INSIDE(1.0),
    OUTSIDE(0.0),
    MIXED(0.5);

    private final double insideFraction;

    Inputs(double insideFraction) {
      this.insideFraction = insideFraction;
    }
  }

  // Power of two, so that the index wraps with a mask.
  private static final int SIZE = 4096;
  private static final int MASK = SIZE - 1;

  @Param public Inputs inputs;

  private int[] xs;
  private int[] ys;
  private int[] zs;
  private int next;

  @Setup
  public void setUp() {
    Random random = new Random(42);
    xs = values(random, inputs.insideFraction);
    ys = values(random, inputs.insideFraction);
    zs = values(random, inputs.insideFraction);
  }

  // --- EA on (default) ---

  @Benchmark
  public int constructorNoEscape() {
    int i = next++ & MASK;
    return new BoxedA(xs[i], ys[i], zs[i]).sum();
  }

  @Benchmark
  public int builderNoEscape() {
    int i = next++ & MASK;
    return BoxedA.builder().x(xs[i]).y(ys[i]).z(zs[i]).build().sum();
  }

  @Benchmark
  public BoxedA constructorEscape() {
    int i = next++ & MASK;
    return new BoxedA(xs[i], ys[i], zs[i]);
  }

  @Benchmark
  public BoxedA builderEscape() {
    int i = next++ & MASK;
    return BoxedA.builder().x(xs[i]).y(ys[i]).z(zs[i]).build();
  }

  // --- EA off: control group ---

  @Benchmark
  @Fork(jvmArgsAppend = {"-Xms1g", "-Xmx1g", "-XX:-DoEscapeAnalysis"})
  public int constructorNoEscapeWithNoEA() {
    int i = next++ & MASK;
    return new BoxedA(xs[i], ys[i], zs[i]).sum();
  }

  @Benchmark
  @Fork(jvmArgsAppend = {"-Xms1g", "-Xmx1g", "-XX:-DoEscapeAnalysis"})
  public int builderNoEscapeWithNoEA() {
    int i = next++ & MASK;
    return BoxedA.builder().x(xs[i]).y(ys[i]).z(zs[i]).build().sum();
  }

  @Benchmark
  @Fork(jvmArgsAppend = {"-Xms1g", "-Xmx1g", "-XX:-DoEscapeAnalysis"})
  public BoxedA builderEscapeWithNoEA() {
    int i = next++ & MASK;
    return BoxedA.builder().x(xs[i]).y(ys[i]).z(zs[i]).build();
  }

  /// Values of which exactly `insideFraction` are in the cache range, in random order.
  private static int[] values(Random random, double insideFraction) {
    int[] values = new int[SIZE];
    int insideCount = (int) (SIZE * insideFraction);
    for (int i = 0; i < SIZE; i++) {
      values[i] = i < insideCount ? random.nextInt(-128, 128) : random.nextInt(1_000, 1_000_000);
    }
    for (int i = SIZE - 1; i > 0; i--) {
      int j = random.nextInt(i + 1);
      int swapped = values[i];
      values[i] = values[j];
      values[j] = swapped;
    }
    return values;
  }
}
