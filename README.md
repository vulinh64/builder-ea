# Does escape analysis remove the builder? (`A.builder()…build()` vs `new A(…)`)

> **TL;DR:** In normal use, the builder pattern won't noticeably affect your app's performance:
> once the code is hot, the JIT's escape analysis removes the builder object. So choose based on
> readability. For classes or records with many fields, prefer a builder (Lombok's `@Builder` or a
> simple hand-written one): each value is named, so the code is easier to read and it's harder to
> swap two arguments of the same type. The trade-off is that the compiler won't tell you about a
> field you forgot to set, so check required fields in the constructor.
>
> *Measured on JDK 25 with Lombok and three-field records; see
> [Limits](#limits-when-the-builder-would-not-be-free) for when the builder isn't free.*

## Answer

**Yes.** On JDK 25 (HotSpot C2), escape analysis removes the Lombok builder entirely.

- When the object never leaves the method, both `new A(x, y, z)` and
  `A.builder().x(x).y(y).z(z).build()` allocate **0 bytes**: C2 replaces the objects with plain
  local values (scalar replacement).
- When the record is returned, it must exist, but the builder still doesn't: both forms allocate
  the same **24 bytes** (one record), at the same speed within the error bars.
- With escape analysis switched off (`-XX:-DoEscapeAnalysis`), the builder costs what you would
  expect without it: **48 bytes** (builder + record) and about twice the time of the constructor.

So in normal use, the builder pattern adds no allocation once C2 has compiled the code, and its
time cost is zero or close to it (at most about 0.3 ns per call in these runs).

The same holds with `Integer` components and values outside the `Integer` cache, where each call
boxes three new `Integer`s: escape analysis removes all five objects when nothing escapes, and
the builder still adds no allocation when the record escapes. The 0.3 ns comes from this run, in
the case where nothing escapes. See
[Second run: `Integer` instead of `int`](#second-run-integer-instead-of-int).

## What was measured

The benchmark is
[`src/main/java/lab/ea/BuilderVsConstructorBenchmark.java`](src/main/java/lab/ea/BuilderVsConstructorBenchmark.java).
It uses a three-component record with Lombok's `@Builder`,
[`A.java`](src/main/java/lab/ea/A.java):

```java
@Builder
public record A(int x, int y, int z) {
  int sum() { return x + y + z; }
}
```

The inputs `x`, `y`, `z` are non-final fields of the JMH `@State`, so the JIT can't constant-fold
them away.

| Benchmark | Code | Does the record escape? |
|---|---|---|
| `constructorNoEscape` | `new A(x, y, z).sum()` | No (only an `int` is returned) |
| `builderNoEscape` | `A.builder().x(x).y(y).z(z).build().sum()` | No |
| `constructorEscape` | `return new A(x, y, z)` | Yes |
| `builderEscape` | `return A.builder().x(x).y(y).z(z).build()` | Yes (the builder itself doesn't) |
| `*WithNoEA` | same code, forked with `-XX:-DoEscapeAnalysis` | Control group (all but `constructorEscape`) |

The raw JMH files linked below were recorded when these methods were still named `*_noEA`.

### Why bytes per operation, not time

Timing can't tell you whether escape analysis ran. The allocation profiler (`-prof gc`) can: its
`gc.alloc.rate.norm` metric is the number of bytes allocated per benchmark call. 0 B/op means the
allocation was removed. A multiple of the object size tells you how many objects were really
allocated: a 3-`int` record is a 12-byte object header plus 12 bytes of ints = 24 bytes, and the
Lombok builder is another 24. (JDK 25 has compact object headers off by default.)

## Results

| Benchmark | Escape analysis | Bytes allocated / op | Time / op (ns) |
|---|---|---:|---:|
| `constructorNoEscape` | on | **≈ 0** | 0.595 ± 0.032 |
| `builderNoEscape` | on | **≈ 0** | 0.630 ± 0.158 |
| `constructorEscape` | on | 24 | 2.838 ± 0.348 |
| `builderEscape` | on | **24** | 3.118 ± 1.310 |
| `constructorNoEscapeWithNoEA` | off | 24 | 3.328 ± 0.718 |
| `builderNoEscapeWithNoEA` | off | 48 | 6.592 ± 0.653 |
| `builderEscapeWithNoEA` | off | 48 | 9.224 ± 2.296 |

Raw JMH output: [`results/2026-12-22-jdk25.json`](results/2026-12-22-jdk25.json).

"≈ 0" is JMH's `≈ 10⁻⁵ B/op`: allocation noise from the harness itself, not the benchmark.
Errors are 99.9% confidence intervals over 10 measurements (2 forks × 5 iterations).

### Reading the results

1. **Escape analysis on, object stays in the method:** constructor and builder both allocate
   nothing and run in about 0.6 ns, which is just the cost of adding three ints.
2. **Escape analysis on, record returned:** both allocate exactly one record (24 B). The builder
   allocation is gone even though the record it builds escapes, because the builder itself never
   leaves the method. The time difference (3.1 vs 2.8 ns) is inside the error bars.
3. **Escape analysis off:** the builder allocates two objects (48 B) and the constructor one
   (24 B), and the builder is about 2× slower. That confirms the zero-cost result above comes from
   escape analysis, not from the benchmark being optimized away in some other way.

## Limits: when the builder would *not* be free

Escape analysis only works on code C2 has inlined into one compilation unit. A short Lombok
builder used in a small method is the easiest possible case. The builder (or the record) would
be allocated for real if:

- the builder is passed to a method that isn't inlined (the method is too large, too deep in the
  call chain, or called through an interface with many implementations);
- the builder is stored in a field, a collection, or anything else outside the method;
- the builder is filled in across branches or loop iterations, which can defeat scalar
  replacement where control flow merges;
- the code runs only in the interpreter or C1 (before C2 compiles it, or with tiered compilation
  limited to C1).

None of these were tested here.

## Second run: `Integer` instead of `int`

A harder case:
[`BoxedBuilderVsConstructorBenchmark`](src/main/java/lab/ea/BoxedBuilderVsConstructorBenchmark.java)
is the same benchmark with `record BoxedA(Integer x, Integer y, Integer z)`
([`BoxedA.java`](src/main/java/lab/ea/BoxedA.java)). The inputs are still
`int` fields, now set to 1000, 2000 and 3000, so every call autoboxes three values through
`Integer.valueOf`. These values are outside the `Integer` cache (−128..127), so each box is a real
`new Integer` unless escape analysis removes it. Each call can now create five objects: three
`Integer`s, the builder and the record.

Object sizes on JDK 25 (12-byte header, 4-byte compressed references): `Integer` 16 B, record
24 B (three references), builder 24 B.

### Results

| Benchmark | Escape analysis | Bytes / op | Objects allocated | Time / op (ns) |
|---|---|---:|---|---:|
| `constructorNoEscape` | on | **≈ 0** | none | 1.400 ± 0.045 |
| `builderNoEscape` | on | **≈ 0** | none | 1.698 ± 0.013 |
| `constructorEscape` | on | 72 | record + 3 `Integer` | 7.284 ± 0.113 * |
| `builderEscape` | on | **72** | record + 3 `Integer` | 7.093 ± 0.189 |
| `constructorNoEscapeWithNoEA` | off | 72 | record + 3 `Integer` | 7.402 ± 0.421 |
| `builderNoEscapeWithNoEA` | off | 96 | builder + record + 3 `Integer` | 9.595 ± 0.145 |
| `builderEscapeWithNoEA` | off | 96 | builder + record + 3 `Integer` | 9.995 ± 0.538 |

\* From a rerun of the two `*Escape` benchmarks. The first run gave 11.880 ± 6.937 ns, which is
too noisy to use: one fork was much slower. The bytes per op were 72 in both runs; the rerun's
`builderEscape` time was 7.739 ± 1.391 ns. The rerun's raw output wasn't saved.

Raw JMH output (first run):
[`results/2026-12-22-jdk25-boxed.json`](results/2026-12-22-jdk25-boxed.json).

### What changed compared with `int`

1. **Escape analysis still removes everything when nothing escapes.** All five objects, including
   the three new `Integer`s, are gone: 0 B per op. C2 inlines `Integer.valueOf` and
   `intValue()` and treats each box like any other object that doesn't escape.
2. **The builder still costs nothing when the record escapes.** Constructor and builder both
   allocate 72 B, and their times are equal within the error bars. The builder disappears even
   though the `Integer`s it held escape with the record.
3. **Boxing is the real cost, not the builder.** When the record escapes, the `Integer` version
   allocates 72 B against 24 B for `int`, three times as much, and takes about 7 ns against 3.
   The builder adds no allocation on top of that. With escape analysis on, its only time
   difference outside the error bars is when nothing escapes: about 0.3 ns longer than the
   constructor (1.70 against 1.40 ns, and 1.70 against 1.38 ns in the rerun with null checks
   below). The cause wasn't investigated.
4. **Even the allocation-free case is slower than with `int`:** 1.4–1.7 ns against 0.6 ns. With
   the objects gone, the likely remaining cost is `Integer.valueOf`'s check of whether the value
   is in the cache range, which stays in the code. That is an inference from the numbers, not
   something checked in the generated assembly.

So the conclusion doesn't change: the choice between builder and constructor doesn't affect
allocation. The choice between `int` and `Integer` does, as soon as the record is kept.

### With null checks in the record

`BoxedA` now has a compact constructor that rejects `null` with `Objects.requireNonNull` for
each component. The table above was measured before the checks were added; this is the same
benchmark rerun with them.

| Benchmark | Bytes / op, before → with checks | Time / op (ns), before → with checks |
|---|---|---|
| `constructorNoEscape` | ≈ 0 → ≈ 0 | 1.400 ± 0.045 → 1.382 ± 0.062 |
| `builderNoEscape` | ≈ 0 → ≈ 0 | 1.698 ± 0.013 → 1.702 ± 0.014 |
| `constructorEscape` | 72 → 72 | 7.284 ± 0.113 → 7.291 ± 0.148 |
| `builderEscape` | 72 → 72 | 7.093 ± 0.189 → 8.290 ± 2.859 |
| `constructorNoEscapeWithNoEA` | 72 → 72 | 7.402 ± 0.421 → 8.011 ± 1.353 |
| `builderNoEscapeWithNoEA` | 96 → 96 | 9.595 ± 0.145 → 10.187 ± 0.134 |
| `builderEscapeWithNoEA` | 96 → 96 | 9.995 ± 0.538 → 10.539 ± 0.258 |

Raw JMH output:
[`results/2026-12-22-jdk25-boxed-nonnull.json`](results/2026-12-22-jdk25-boxed-nonnull.json).

- **No change in allocation.** Passing each value through `requireNonNull` doesn't make it
  escape: the method is tiny and always inlined.
- **No measurable cost with escape analysis on.** The values come from autoboxing, and a newly
  created `Integer` can't be `null`, so C2 can remove the checks. The one wider result
  (`builderEscape`, ± 2.9 ns) is noise: its range includes the old value.
- **With escape analysis off, the times are about 0.5 ns higher**, and for
  `builderNoEscapeWithNoEA` the ranges don't overlap. That may be the checks, or just the
  difference between two separate runs on a laptop CPU. Either way it's a fraction of a
  nanosecond, and only with escape analysis switched off.

## Third run: inputs inside and outside the `Integer` cache

In the second run every input is outside the cache. With inputs on both sides of the range, a box
can be either a cached object or a new one, and C2 has to handle one variable that may point to
either. That kind of merge is a known weak spot of escape analysis.

[`MixedCacheBuilderVsConstructorBenchmark`](src/main/java/lab/ea/MixedCacheBuilderVsConstructorBenchmark.java)
runs the same code (with `BoxedA`, including its null checks) on inputs read from arrays: all
inside the cache, all outside, or exactly half of each in random order. Mixed inputs need 1.5 new
`Integer`s per call on average, which is 24 B if none are removed.

### Results on JDK 25

Each cell is bytes / op, then time / op in ns.

| Benchmark | Escape analysis | Inside | Outside | Mixed |
|---|---|---:|---:|---:|
| `constructorNoEscape` | on | ≈ 0, 2.874 ± 0.012 | ≈ 0, 1.939 ± 0.012 | **≈ 0**, 3.186 ± 0.195 |
| `builderNoEscape` | on | ≈ 0, 2.867 ± 0.031 | ≈ 0, 1.946 ± 0.010 | **≈ 0**, 2.964 ± 0.234 |
| `constructorEscape` | on | 24, 4.976 ± 0.043 | 72, 7.300 ± 0.171 | 48, 6.975 ± 0.224 |
| `builderEscape` | on | 24, 3.658 ± 0.110 | 72, 7.223 ± 0.155 | **48**, 6.448 ± 0.329 |
| `constructorNoEscapeWithNoEA` | off | 24, 5.262 ± 0.043 | 72, 7.423 ± 0.249 | 48, 8.254 ± 2.034 |
| `builderNoEscapeWithNoEA` | off | 48, 7.410 ± 3.267 | 96, 10.628 ± 1.152 | 72, 10.318 ± 0.327 |
| `builderEscapeWithNoEA` | off | 48, 7.938 ± 0.424 | 96, 10.679 ± 0.715 | 72, 12.007 ± 0.439 |

Raw JMH output:
[`results/2026-12-22-jdk25-mixed-cache.json`](results/2026-12-22-jdk25-mixed-cache.json).

- **Mixed inputs don't bring the allocations back.** When nothing escapes, builder and constructor
  both still allocate 0 B.
- **The builder is still removed when the record escapes.** Both forms allocate the same: the
  record plus the `Integer`s that aren't cached.
- **The builder isn't slower here.** With escape analysis on, it is as fast as the constructor or
  faster. The 0.3 ns gap from the second run doesn't show up with these inputs.

### Why it works

JDK 25's C2 has an optimization for such merges, `ReduceAllocationMerges`
([JDK-8287061](https://mail.openjdk.org/pipermail/hotspot-dev/2023-July/076937.html)). Switching C2
optimizations off one by one shows its effect. Bytes per op when nothing escapes; constructor and
builder give the same numbers in every row:

| JDK 25 flags | Outside | Mixed |
|---|---:|---:|
| default | ≈ 0 | **≈ 0** |
| `-XX:-EliminateAutoBox` | ≈ 0 | ≈ 0 |
| `-XX:-AggressiveUnboxing` | ≈ 0 | ≈ 0 |
| `-XX:-ReduceAllocationMerges` | 32 | 16 |
| `-XX:-ReduceAllocationMerges -XX:-EliminateAutoBox` | 48 | 24 |

Raw JMH output (1 fork instead of 2):
[`results/2026-12-22-jdk25-mixed-cache-flags.json`](results/2026-12-22-jdk25-mixed-cache-flags.json).

The builder and the record are removed in every row. What stays without the optimization are
`Integer`s, and the constructor keeps the same ones, so this is a cost of boxing, not of the builder.

> For reference: JDK 21 doesn't have this optimization, and Temurin 21.0.13.1 allocates the same
> 32 and 16 B as JDK 25 with it switched off
> ([raw output](results/2026-12-22-jdk21-mixed-cache.json)).

## Environment

| Info | Value |
|---|---|
| Date | 22 Dec 2026 |
| JVM | OpenJDK 25.0.5.1 (Eclipse Temurin 25.0.5.1+2), 64-bit Server VM, default GC |
| JVM flags | `-Xms1g -Xmx1g` (plus `-XX:-DoEscapeAnalysis` for `*WithNoEA`) |
| Object headers | Standard (12 bytes); compact headers are off by default in JDK 25 |
| CPU | Intel Core 5 120U, 12 logical CPUs |
| Memory | 31 GB |
| OS | Linux 7.0.0-44-generic |
| JMH | 1.37, mode `AverageTime`, 5 × 1 s warm-up, 5 × 1 s measurement, 2 forks (1 for the flag runs) |
| Lombok | 1.18.48 |

This is a laptop CPU with frequency scaling, which explains the wider error bars on some rows.
The allocation numbers don't depend on it.

## How to run it

Building and running need JDK 25.

```sh
mvn package
java -jar target/benchmarks.jar -prof gc
```

The jar now holds three benchmark classes, so a full run takes about 12 minutes. To run one,
pass a regex: `'BuilderVsConstructorBenchmark'` matches all three classes, so use
`'^lab.ea.BuilderVsConstructorBenchmark'` for the `int` run, `'Boxed'` for the `Integer` run and
`'MixedCache'` for the mixed-cache run,
for example `java -jar target/benchmarks.jar 'Boxed' -prof gc`. Add `-rf json -rff results.json` to save
the results as JSON.

To switch off a C2 optimization, as in the third run (the first flag unlocks the diagnostic ones):

```sh
java -jar target/benchmarks.jar 'MixedCache.*NoEscape$' -p inputs=OUTSIDE,MIXED -f 1 -prof gc \
  -jvmArgsAppend "-Xms1g -Xmx1g -XX:+UnlockDiagnosticVMOptions -XX:-ReduceAllocationMerges"
```

> Note: the benchmarks call a multi-component record's constructor (`new A(…)`, `new BoxedA(…)`) on purpose. It breaks
> the project's "build records through the builder" style rule because it is the thing being
> compared.
