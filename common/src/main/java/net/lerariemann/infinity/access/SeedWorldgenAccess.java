package net.lerariemann.infinity.access;

import net.lerariemann.infinity.options.SeedWorldgen;
import org.jetbrains.annotations.Nullable;

/** Generator-owned storage; no global registry retains a world or generator. */
public interface SeedWorldgenAccess {
    @Nullable SeedWorldgen infinity$getSeedWorldgen();
    void infinity$bindSeedWorldgen(SeedWorldgen worldgen);
}
