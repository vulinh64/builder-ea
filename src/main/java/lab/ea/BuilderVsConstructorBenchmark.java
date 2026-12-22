package lab.ea;

import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Does C2 escape analysis remove the allocations of {@code A.builder().x().y().z().build()} the
 * same way it removes {@code new A(x, y, z)}?
 *
 * <p>Read the answer from {@code -prof gc}, column {@code gc.alloc.rate.norm} (bytes per op):
 *
 * <ul>
 *   <li>{@code *NoEscape}: object(s) never leave the method. 0 B/op means scalar replacement worked
 *       (builder: both the builder and the record were eliminated).
 *   <li>{@code *Escape}: the record is returned, so it must exist; the builder still need not.
 *       Expect one record (~24 B) for both if the builder is eliminated, ~48 B if not.
 *   <li>{@code *_noEA}: same code with {@code -XX:-DoEscapeAnalysis}, the control group showing
 *       what is allocated when EA is off.
 * </ul>
 *
 * <p>{@code new A(x, y, z)} with a three-component record breaks the "builder only" style rule on
 * purpose: it is the thing being compared.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(
    value = 2,
    jvmArgsAppend = {"-Xms1g", "-Xmx1g"})
@State(Scope.Thread)
@SuppressWarnings({"java:S9438", "FieldMayBeFinal"}) // deliberately
public class BuilderVsConstructorBenchmark {

  // Non-final state fields: the JIT can't constant-fold them away.
  private int x = 1;
  private int y = 2;
  private int z = 3;

  // --- EA on (default) ---

  @Benchmark
  public int constructorNoEscape() {
    return new A(x, y, z).sum();
  }

  @Benchmark
  public int builderNoEscape() {
    return A.builder().x(x).y(y).z(z).build().sum();
  }

  @Benchmark
  public A constructorEscape() {
    return new A(x, y, z);
  }

  @Benchmark
  public A builderEscape() {
    return A.builder().x(x).y(y).z(z).build();
  }

  // --- EA off: control group ---

  @Benchmark
  @Fork(jvmArgsAppend = {"-Xms1g", "-Xmx1g", "-XX:-DoEscapeAnalysis"})
  public int constructorNoEscapeWithNoEA() {
    return new A(x, y, z).sum();
  }

  @Benchmark
  @Fork(jvmArgsAppend = {"-Xms1g", "-Xmx1g", "-XX:-DoEscapeAnalysis"})
  public int builderNoEscapeWithNoEA() {
    return A.builder().x(x).y(y).z(z).build().sum();
  }

  @Benchmark
  @Fork(jvmArgsAppend = {"-Xms1g", "-Xmx1g", "-XX:-DoEscapeAnalysis"})
  public A builderEscapeWithNoEA() {
    return A.builder().x(x).y(y).z(z).build();
  }
}
