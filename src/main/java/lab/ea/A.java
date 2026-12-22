package lab.ea;

import lombok.Builder;

/** The record measured by {@link BuilderVsConstructorBenchmark}. */
@Builder
public record A(int x, int y, int z) {

  int sum() {
    return x + y + z;
  }
}
