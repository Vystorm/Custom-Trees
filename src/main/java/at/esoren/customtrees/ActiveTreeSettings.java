package at.esoren.customtrees;

/** Atomic immutable settings/profile snapshot used by tick and generation callbacks. */
record ActiveTreeSettings(TreeSettings settings, BiomeGrowthProfiles biomeProfiles, ForestMix forestMix, GroundCover groundCover,
        TreeForms forms) {
    static final ActiveTreeSettings EMPTY = new ActiveTreeSettings(null, BiomeGrowthProfiles.EMPTY);

    ActiveTreeSettings {
        if (forestMix == null) forestMix = ForestMix.OFF;
        if (groundCover == null) groundCover = GroundCover.OFF;
        if (forms == null) forms = TreeForms.EMPTY;
    }

    ActiveTreeSettings(TreeSettings settings, BiomeGrowthProfiles biomeProfiles, ForestMix forestMix, GroundCover groundCover) {
        this(settings, biomeProfiles, forestMix, groundCover, TreeForms.EMPTY);
    }

    /** Without forest mix and ground cover (the behaviour before 1.51.0). */
    ActiveTreeSettings(TreeSettings settings, BiomeGrowthProfiles biomeProfiles) {
        this(settings, biomeProfiles, ForestMix.OFF, GroundCover.OFF);
    }
}
