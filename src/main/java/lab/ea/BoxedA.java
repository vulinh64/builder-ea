package lab.ea;

import java.util.Objects;
import lombok.Builder;

/// The record measured by [BoxedBuilderVsConstructorBenchmark] and
/// [MixedCacheBuilderVsConstructorBenchmark].
@Builder
public record BoxedA(Integer x, Integer y, Integer z) {

  public BoxedA {
    Objects.requireNonNull(x, "x");
    Objects.requireNonNull(y, "y");
    Objects.requireNonNull(z, "z");
  }

  int sum() {
    return x + y + z;
  }
}
