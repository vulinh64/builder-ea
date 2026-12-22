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
 * {@link BuilderVsConstructorBenchmark} with {@code Integer} components instead of {@code int}.
 *
 * <p>The inputs are {@code int} fields outside the {@code Integer} cache range (-128..127), so
 * every call autoboxes three values through {@code Integer.valueOf}, and each one is a real {@code
 * new Integer} unless escape analysis removes it. Per op that is up to five objects: three {@code
 * Integer}s, the builder and the record.
 *
 * <p>Expected sizes on JDK 25 (12-byte headers, compressed references): {@code Integer} 16 B,
 * record 24 B, builder 24 B.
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
public class BoxedBuilderVsConstructorBenchmark {

  // Non-final ints outside the Integer cache: each use as an Integer boxes a new object.
  private int x = 1000;
  private int y = 2000;
  private int z = 3000;

  // --- EA on (default) ---

  @Benchmark
  public int constructorNoEscape() {
    return new BoxedA(x, y, z).sum();
  }

  @Benchmark
  public int builderNoEscape() {
    return BoxedA.builder().x(x).y(y).z(z).build().sum();
  }

  @Benchmark
  public BoxedA constructorEscape() {
    return new BoxedA(x, y, z);
  }

  @Benchmark
  public BoxedA builderEscape() {
    return BoxedA.builder().x(x).y(y).z(z).build();
  }

  // --- EA off: control group ---

  @Benchmark
  @Fork(jvmArgsAppend = {"-Xms1g", "-Xmx1g", "-XX:-DoEscapeAnalysis"})
  public int constructorNoEscapeWithNoEA() {
    return new BoxedA(x, y, z).sum();
  }

  @Benchmark
  @Fork(jvmArgsAppend = {"-Xms1g", "-Xmx1g", "-XX:-DoEscapeAnalysis"})
  public int builderNoEscapeWithNoEA() {
    return BoxedA.builder().x(x).y(y).z(z).build().sum();
  }

  @Benchmark
  @Fork(jvmArgsAppend = {"-Xms1g", "-Xmx1g", "-XX:-DoEscapeAnalysis"})
  public BoxedA builderEscapeWithNoEA() {
    return BoxedA.builder().x(x).y(y).z(z).build();
  }
}
