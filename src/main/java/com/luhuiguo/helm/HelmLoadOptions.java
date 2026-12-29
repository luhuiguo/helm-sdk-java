// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;

/** Configuration options for loading the bundled native Helm library and dispatching FFM calls. */
public final class HelmLoadOptions {
  private final Path extractDirectory;
  private final boolean allowEmbeddedLibrary;
  private final Executor nativeCallExecutor;

  private HelmLoadOptions(Builder builder) {
    this.extractDirectory = builder.extractDirectory;
    this.allowEmbeddedLibrary = builder.allowEmbeddedLibrary;
    this.nativeCallExecutor = builder.nativeCallExecutor;
  }

  /**
   * Returns default options (auto-detected private extraction/cache directory, embedded Spring
   * Boot/shaded JAR support enabled, direct caller-thread FFM dispatch).
   *
   * @return default load options
   */
  public static HelmLoadOptions defaults() {
    return builder().build();
  }

  /**
   * Creates a new builder for load options.
   *
   * @return options builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Optional explicit directory used to extract or cache the verified native library (useful on
   * hardened Linux containers with {@code noexec} {@code /tmp} or custom Windows cache paths).
   *
   * @return optional extraction directory
   */
  public Optional<Path> extractDirectory() {
    return Optional.ofNullable(extractDirectory);
  }

  /**
   * Whether automatic loading may also extract a SHA-256 and coordinate-verified native binary from
   * nested JARs (such as Spring Boot {@code BOOT-INF/lib/}) or shaded/uber JARs.
   *
   * @return {@code true} if embedded classpath layouts are allowed
   */
  public boolean allowEmbeddedLibrary() {
    return allowEmbeddedLibrary;
  }

  /**
   * Optional platform-thread {@link Executor} used to offload blocking FFM downcalls when invoked
   * from Java virtual threads (prevents virtual-thread carrier pinning).
   *
   * @return optional native call executor
   */
  public Optional<Executor> nativeCallExecutor() {
    return Optional.ofNullable(nativeCallExecutor);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) {
      return true;
    }
    if (!(obj instanceof HelmLoadOptions other)) {
      return false;
    }
    return allowEmbeddedLibrary == other.allowEmbeddedLibrary
        && Objects.equals(extractDirectory, other.extractDirectory)
        && Objects.equals(nativeCallExecutor, other.nativeCallExecutor);
  }

  @Override
  public int hashCode() {
    return Objects.hash(extractDirectory, allowEmbeddedLibrary, nativeCallExecutor);
  }

  @Override
  public String toString() {
    return "HelmLoadOptions[extractDirectory="
        + (extractDirectory == null ? "<default>" : "<configured>")
        + ", allowEmbeddedLibrary="
        + allowEmbeddedLibrary
        + ", nativeCallExecutor="
        + (nativeCallExecutor != null)
        + "]";
  }

  /** Fluent builder for {@link HelmLoadOptions}. */
  public static final class Builder {
    private Path extractDirectory;
    private boolean allowEmbeddedLibrary = true;
    private Executor nativeCallExecutor;

    private Builder() {}

    /**
     * Sets an explicit host directory for extracting/caching the verified native library.
     *
     * @param directory absolute writable and executable host directory
     * @return this builder
     */
    public Builder extractDirectory(Path directory) {
      this.extractDirectory = directory;
      return this;
    }

    /**
     * Enables or disables extracting verified native companions from Spring Boot nested JARs or
     * shaded/uber JARs. Defaults to {@code true}.
     *
     * @param allow whether embedded layouts are permitted
     * @return this builder
     */
    public Builder allowEmbeddedLibrary(boolean allow) {
      this.allowEmbeddedLibrary = allow;
      return this;
    }

    /**
     * Configures a platform-thread executor to run blocking FFM downcalls without pinning virtual
     * thread carriers.
     *
     * @param executor platform-thread executor
     * @return this builder
     */
    public Builder nativeCallExecutor(Executor executor) {
      this.nativeCallExecutor = executor;
      return this;
    }

    /**
     * Builds the immutable options instance.
     *
     * @return load options
     */
    public HelmLoadOptions build() {
      return new HelmLoadOptions(this);
    }
  }
}
