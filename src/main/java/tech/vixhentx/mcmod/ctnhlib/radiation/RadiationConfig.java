package tech.vixhentx.mcmod.ctnhlib.radiation;

import dev.toma.configuration.Configuration;
import dev.toma.configuration.config.Config;
import dev.toma.configuration.config.Configurable;
import dev.toma.configuration.config.format.ConfigFormats;

/**
 * 辐射引擎配置（跟随本仓库既有约定：Toma Configuration + YAML，与各模块的 {@code *Config} 一致）。
 *
 * <p>
 * 独立成一份文件：{@code config/ctnhlib_radiation.yaml}。刻意不并进 {@code ctnhlib.yaml}——辐射是全模块
 * 共用的横切系统，独立文件便于整合包作者单独抄配置、也便于将来整体迁移命名空间。
 *
 * <p>
 * 只放"引擎怎么算"的开关与常数，不放任何具体维度/物品的数值——那些属于数据层（{@link RadiationBindings}）
 * 与消费模块（Astral 的行星本底、Core 的机器源）。默认值按"能立刻跑起来且不影响原版生存"取向：引擎开启，
 * 但只有本底剂量，且本底约 0.1 µSv/h。
 *
 * <p>
 * 访问器都做了"未初始化即退回默认值"的保护：配置在 {@link #init()} 之前被读到（极早期事件、其他模块静态块）
 * 时会返回内置默认值，而不是 NPE——引擎不应该因为一次早调用把服务端带崩。
 */
@Config(id = "ctnhlib_radiation")
public class RadiationConfig {

    public static RadiationConfig INSTANCE;

    private static final Object LOCK = new Object();

    /** 由 {@code CommonProxy} 在 mod 构造期调用一次。 */
    public static void init() {
        synchronized (LOCK) {
            if (INSTANCE == null) {
                INSTANCE = Configuration.registerConfig(RadiationConfig.class, ConfigFormats.yaml())
                        .getConfigInstance();
            }
        }
    }

    @Configurable
    @Configurable.Comment("Radiation engine")
    public Radiation radiation = new Radiation();

    public static class Radiation {

        @Configurable
        @Configurable.Comment({
                "Enable the radiation engine (background sampling + future source field).",
                "Disabling it keeps existing dose data on entities untouched." })
        public boolean enabled = true;

        @Configurable
        @Configurable.Comment("Sampling cadence and spatial parameters")
        public Simulation simulation = new Simulation();

        @Configurable
        @Configurable.Comment("Per-feature toggles")
        public Features features = new Features();

        @Configurable
        @Configurable.Comment("Unit conversion and survival thresholds")
        public Physics physics = new Physics();

        @Configurable
        @Configurable.Comment("Background exposure and career dose recovery")
        public DoseSettings dose = new DoseSettings();

        @Configurable
        @Configurable.Comment("Staged symptoms as the career dose grows")
        public SymptomSettings symptoms = new SymptomSettings();

        @Configurable
        @Configurable.Comment("Debug helpers")
        public Debug debug = new Debug();
    }

    public static class Features {

        @Configurable
        @Configurable.Comment({
                "Radioactive items carried in the inventory/armor/hands irradiate their bearer.",
                "This is what replaces GT's per-tick inventory hazard progression." })
        public boolean inventoryRadiation = true;

        @Configurable
        @Configurable.Comment({
                "Take over GT's per-material radiation progress (radioactiveHazard).",
                "When on, any material the engine can derive an isotope composition for stops feeding",
                "CARCINOGEN directly and is instead handled by the Bq/Sv pipeline; dust hazards such as",
                "asbestos/arsenic/silica keep using GT's path.",
                "Turn it off to compare against vanilla GT behaviour." })
        public boolean takeoverGtHazards = true;

        @Configurable
        @Configurable.Comment({
                "Feed accumulated Sv back into GT's CARCINOGEN condition so the existing symptom ladder",
                "still drives the visible consequences. Turn off only if another module consumes Dose itself." })
        public boolean medicalBridge = true;

        @Configurable
        @Configurable.Comment({
                "Placed radioactive blocks and fluids act as world radiation sources.",
                "Scanning is budgeted (see simulation.chunksPerScanInterval) and uses the block state palette,",
                "so chunks without any radioactive state cost almost nothing." })
        public boolean worldSources = true;

        @Configurable
        @Configurable.Comment("Radioactive item entities dropped in the world act as world sources.")
        public boolean droppedItemRadiation = true;

        @Configurable
        @Configurable.Comment({
                "World sources contaminate the air/water/soil of their own chunk over time, and contaminated",
                "chunks irradiate whoever stands in them. Spread to neighbouring chunks is not implemented yet." })
        public boolean chunkContamination = true;

        @Configurable
        @Configurable.Comment({
                "Use NuclearCraft's per-isotope 'radiation' scalar (Rad/tick) as a second dose channel.",
                "DEFAULT OFF: NuclearCraft-Neoteric ships that table but never consumes it (its machines and",
                "bombs go through the Nuclear-Radiation API instead, which is the Bq/Sv model this engine",
                "already mirrors). Turn this on only if you deliberately want NC's numbers to win over the",
                "activity-based physics." })
        public boolean useNuclearCraftValues = false;

        @Configurable
        @Configurable.Comment({
                "Ray-cast shielding between the player's eyes and each source direction (voxel DDA + Beer-Lambert).",
                "μ is derived from GT materials: μ_γ ≈ 0.0045 × Z_per_block, μ_n ≈ 0.01 + 1.2 × hydrogen share.",
                "Turn off to compare against the previous 'walls do nothing' behaviour." })
        public boolean rayShielding = true;
    }

    public static class Simulation {

        @Configurable
        @Configurable.Comment({
                "Entity dose sampling interval in ticks. Default 5 (4 samples per second).",
                "Radiation is a low-frequency quantity; there is no need to sample per tick." })
        @Configurable.Range(min = 1, max = 200)
        public int entityIntervalTicks = 5;

        @Configurable
        @Configurable.Comment("World field (source -> sub-chunk vector) recompute interval in ticks.")
        @Configurable.Range(min = 1, max = 200)
        public int worldIntervalTicks = 5;

        @Configurable
        @Configurable.Comment("Hard cutoff radius in blocks for a single source contribution.")
        @Configurable.Range(min = 1, max = 512)
        public int maxSourceRadiusM = 64;

        @Configurable
        @Configurable.Comment("Lifetime of a cached sub-chunk radiation vector, in ticks.")
        @Configurable.Range(min = 1, max = 400)
        public int chunkVectorTtlTicks = 40;

        @Configurable
        @Configurable.Comment({
                "Maximum chunks scanned for radioactive blocks per world interval.",
                "Scanning only covers chunks around players, so this budget refills the nearby area first.",
                "81 chunks (radius 4) at 8 per interval ≈ 2.5 s to fully cover a teleported player." })
        @Configurable.Range(min = 1, max = 64)
        public int chunksPerScanInterval = 8;

        @Configurable
        @Configurable.Comment({
                "Chunk radius around each player that gets scanned for pre-existing radioactive blocks.",
                "Chunks outside this radius are never scanned (nobody is there to be dosed).",
                "Radius 4 = 9x9 chunks = 144 blocks." })
        @Configurable.Range(min = 1, max = 16)
        public int chunksPerPlayerRadius = 4;
    }

    public static class Physics {

        @Configurable
        @Configurable.Comment({
                "Absorbed dose rate per source activity: Gy/s per Bq.",
                "Physical baseline for pure gamma at 1 m is about 5e-18; the default 1e-16 keeps handheld",
                "sources perceptible. Changing this scales the whole server's radiation, prefer it over",
                "adjusting thresholds." })
        @Configurable.DecimalRange(min = 0.0, max = 1.0)
        public double gyPerBqSecond = 1.0e-16;

        @Configurable
        @Configurable.Comment("Activity floor in Bq. Anything below it counts as fully decayed.")
        @Configurable.DecimalRange(min = 0.0, max = 1.0e30)
        public double activityFloorBq = 1.0;

        @Configurable
        @Configurable.Comment({
                "Minimum activity in Bq for a placed block / fluid / dropped item to become a world source.",
                "Default 1e8 (100 MBq): a plutonium block (~8e8 Bq) qualifies, a uranium block (~4e3 Bq)",
                "does not — which is the physically honest answer, uranium is only dangerous once it is",
                "inside a reactor. Lower it to ~1e6 while testing, or use caesium/cobalt blocks.",
                "Exposure from a carried inventory is not affected by this value." })
        @Configurable.DecimalRange(min = 0.0, max = 1.0e30)
        public double worldSourceMinBq = 1.0e8;

        @Configurable
        @Configurable.Comment({
                "Minimum activity for a DROPPED ITEM to become a world source.",
                "Much lower than worldSourceMinBq on purpose: a dropped item has a real position and the",
                "field applies 1/(d²+1) falloff, so it cannot flood the world the way an inventory can.",
                "Without this, a Pu-239 ingot (90 MBq at the old scale) fell below the block threshold and",
                "irradiated nothing while lying in your face on the ground." })
        @Configurable.DecimalRange(min = 0.0, max = 1.0e30)
        public double droppedItemMinBq = 1.0e5;

        @Configurable
        @Configurable.Comment({
                "Maximum number of nearby sources directly sampled per entity per interval.",
                "The field aggregates everything within maxSourceRadiusM but only the closest N get a",
                "shielding raycast; N bounds the worst case in a room built out of radioactive blocks." })
        @Configurable.Range(min = 1, max = 512)
        public int nearFieldMaxSources = 32;

        @Configurable
        @Configurable.Comment({
                "In-game decay speed multiplier. 1.0 means the half-life field is used as-is.",
                "It also feeds the static-isotope check: effective half-life = half-life / multiplier." })
        @Configurable.DecimalRange(min = 0.0, max = 100.0)
        public double isotopeDecayMultiplier = 1.0;

        @Configurable
        @Configurable.Comment({
                "Isotopes whose effective half-life exceeds this many years are treated as static:",
                "no decay math, no daughter ingrowth, never expire. Default 1000 y covers U-238/U-235/Pu-239." })
        @Configurable.DecimalRange(min = 0.0, max = 1.0e15)
        public double staticHalfLifeYears = 1000.0;

        @Configurable
        @Configurable.Comment({
                "Atoms per one GT material unit. GT reports an ingot as 144 units.",
                "Default 2.5e21 ≈ one unit is one gram, i.e. an ingot weighs the realistic 144 g.",
                "This is the absolute-scale knob: 1.0 → a plutonium ingot is ~4.7 mSv/h at contact,",
                "(roughly real for 144 g of Pu-239 metal), 0.00028 → the earlier '39 mg per ingot' scale.",
                "Uranium stays harmless either way; fission products become lethal at realistic mass." })
        @Configurable.DecimalRange(min = 1.0e10, max = 1.0e25)
        public double atomsPerMaterialUnit = 2.5e21;

        @Configurable
        @Configurable.Comment({
                "Fraction of ALPHA activity from a carried item that actually reaches the body.",
                "Alpha is stopped by a sheet of paper (~4 cm of air) and therefore by the item itself,",
                "its container and any clothing. Keep this at 0 unless you deliberately model exposed",
                "open sources; leaving it non-zero makes every transuranic ingot instantly lethal." })
        @Configurable.DecimalRange(min = 0.0, max = 1.0)
        public double inventoryAlphaPass = 0.0;

        @Configurable
        @Configurable.Comment({
                "Fraction of BETA activity from a carried item that reaches the body.",
                "Beta is stopped by a few mm of plastic or ~1 cm of cloth, so most of it is absorbed by",
                "the item, container and clothing; 0.2 keeps beta emitters perceptible without being absurd." })
        @Configurable.DecimalRange(min = 0.0, max = 1.0)
        public double inventoryBetaPass = 0.2;

        @Configurable
        @Configurable.Comment({
                "Career dose in Sv that fills GT's CARCINOGEN condition completely.",
                "Default 8 Sv is the LD100 order of magnitude for acute whole-body exposure, so the",
                "condition's own ladder (Weakness -> Hunger -> Death) now means something physical.",
                "Lower it to make radiation deadlier without touching any Bq value." })
        @Configurable.DecimalRange(min = 0.001, max = 1.0e6)
        public double svPerFullProgression = 8.0;

        @Configurable
        @Configurable.Comment({
                "Fraction of a world source's activity deposited into its own chunk per second",
                "(apportioned to soil/air/water). Contamination is a long-term effect; raise it if you want",
                "a meltdown to poison the ground within minutes." })
        @Configurable.DecimalRange(min = 0.0, max = 1.0e-2)
        public double contaminationSpreadFactor = 1.0e-8;

        @Configurable
        @Configurable.Comment({
                "NuclearCraft's max_player_rads: the Rad value that counts as a full dose in NC.",
                "It anchors the NC-compatibility channel: 1 NC-Rad = svPerFullProgression / this many Sv.",
                "With the defaults (8 Sv / 1000 Rad) one Rad is 8 mSv, and 1 Rad/tick of exposure is 576 Sv/h." })
        @Configurable.DecimalRange(min = 1.0, max = 1.0e9)
        public double nuclearCraftMaxPlayerRads = 1000.0;

        @Configurable
        @Configurable.Comment({
                "Shielding coefficient per unit of effective atomic number, in 1/block.",
                "μ_γ = clamp(this × Z, 0.01, 0.95). 0.0045 gives lead(Z=82) ≈ 0.37/block, steel(Z=26) ≈ 0.12,",
                "concrete(Z≈11) ≈ 0.05. Lower it to make walls weaker." })
        @Configurable.DecimalRange(min = 0.0, max = 0.1)
        public double shieldingMaterialFactor = 0.0045;

        @Configurable
        @Configurable.Comment({
                "Fallback gamma attenuation (1/block) for solid blocks that are not GT materials",
                "(dirt, stone, vanilla walls). Set to 0 if only GT blocks should shield." })
        @Configurable.DecimalRange(min = 0.0, max = 1.0)
        public double defaultBlockXRayMu = 0.03;

        @Configurable
        @Configurable.Comment("Fallback neutron attenuation (1/block) for non-GT solid blocks.")
        @Configurable.DecimalRange(min = 0.0, max = 1.0)
        public double defaultBlockNeutronMu = 0.005;
    }

    /**
     * 症状阶梯：累积剂量（Sv）到症状阶段的分级。
     *
     * <p>
     * 为什么必须自己分级：GT 的 {@code CARCINOGEN} 症状只在满进度时触发 DEATH，中间的
     * WEAKNESS/HUNGER 分期因为 {@code calculateStage} 的除法永远达不到门槛，于是辐射表现为
     * "毫无征兆 → 突然死亡"。这里按现实急性放射病的刻度补上五档。
     */
    public static class SymptomSettings {

        @Configurable
        @Configurable.Comment({
                "Apply staged status effects as the career dose grows.",
                "Stage 1: nausea + weakness, Stage 2: + hunger + mining fatigue,",
                "Stage 3: + slowness + poison, Stage 4: + wither, Stage 5: + blindness." })
        public boolean stageEffects = true;

        @Configurable
        @Configurable.Comment({
                "Career dose (Sv) where each stage starts. 0.05 / 0.25 / 1 / 2.5 / 5 Sv mirrors the",
                "clinical acute radiation syndrome bands (mild prodrome -> severe -> lethal)." })
        @Configurable.DecimalRange(min = 0.0, max = 1.0e6)
        public double stage1Sv = 0.05;

        @Configurable
        @Configurable.DecimalRange(min = 0.0, max = 1.0e6)
        public double stage2Sv = 0.25;

        @Configurable
        @Configurable.DecimalRange(min = 0.0, max = 1.0e6)
        public double stage3Sv = 1.0;

        @Configurable
        @Configurable.DecimalRange(min = 0.0, max = 1.0e6)
        public double stage4Sv = 2.5;

        @Configurable
        @Configurable.DecimalRange(min = 0.0, max = 1.0e6)
        public double stage5Sv = 5.0;

        @Configurable
        @Configurable.Comment({
                "Re-apply stage effects every this many ticks (they last effectDurationTicks, so the",
                "symptoms visibly pulse and clear once you leave the stage)." })
        @Configurable.Range(min = 1, max = 200)
        public int effectRefreshTicks = 20;

        @Configurable
        @Configurable.Range(min = 20, max = 2400)
        public int effectDurationTicks = 120;

        @Configurable
        @Configurable.Comment({
                "Kill the player once the career dose reaches svPerFullProgression (8 Sv = LD100).",
                "This is the only hard death: stages 1-5 come first, so it is never an instant one-shot",
                "unless a single sample already exceeds the whole dose (e.g. standing in a Co-60 source)." })
        public boolean lethalAtFullProgression = true;

        @Configurable
        @Configurable.Comment("Send a chat warning whenever the symptom stage changes.")
        public boolean stageWarnings = true;
    }

    public static class DoseSettings {

        @Configurable
        @Configurable.Comment({
                "Global background dose rate in uSv/h used when no registered provider speaks up.",
                "Default 0.1 is close to the natural surface background. Set 0 to disable background entirely." })
        @Configurable.DecimalRange(min = 0.0, max = 1.0e6)
        public double defaultBackgroundMicroSvPerHour = 0.1;

        @Configurable
        @Configurable.Comment({
                "Linear recovery of career dose in Sv per in-game hour (metabolic/medical, not physical decay).",
                "Default 2e-3 = 2 mSv/h: anything weaker than that gets cleared, so a plutonium ingot in the",
                "pocket (4.7 mSv/h) nets +2.7 mSv/h and reaches stage 1 after ~18 h.",
                "This is what makes the staged symptoms recoverable instead of permanent." })
        @Configurable.DecimalRange(min = 0.0, max = 1.0)
        public double careerDecayPerHourSv = 2.0e-3;

        @Configurable
        @Configurable.Comment({
                "Hard ceiling of career dose in Sv, guards against NaN/overflow pinning an entity at lethal." })
        @Configurable.DecimalRange(min = 1.0, max = 1.0e9)
        public double maxCareerSv = 1.0e4;
    }

    public static class Debug {

        @Configurable
        @Configurable.Comment("Log every sampled player dose at debug level.")
        public boolean logDose = false;
    }

    /** 保留公开无参构造：配置框架通过反射实例化本类。 */
    public RadiationConfig() {}

    private static Radiation section() {
        RadiationConfig instance = INSTANCE;
        return instance == null ? null : instance.radiation;
    }

    public static boolean enabled() {
        Radiation section = section();
        return section == null || section.enabled;
    }

    // ---- 症状阶梯 ----------------------------------------------------------------

    public static boolean symptomStageEffects() {
        Radiation section = section();
        return section == null || section.symptoms.stageEffects;
    }

    public static boolean symptomLethal() {
        Radiation section = section();
        return section == null || section.symptoms.lethalAtFullProgression;
    }

    public static boolean symptomWarnings() {
        Radiation section = section();
        return section == null || section.symptoms.stageWarnings;
    }

    public static int symptomRefreshTicks() {
        Radiation section = section();
        return section == null ? 20 : Math.max(1, section.symptoms.effectRefreshTicks);
    }

    public static int symptomDurationTicks() {
        Radiation section = section();
        return section == null ? 120 : Math.max(20, section.symptoms.effectDurationTicks);
    }

    /** 五个阶段的起始剂量（Sv），已排序并去掉非法值。 */
    public static double[] symptomThresholds() {
        Radiation section = section();
        if (section == null) return new double[] { 0.05D, 0.25D, 1.0D, 2.5D, 5.0D };
        SymptomSettings settings = section.symptoms;
        double[] raw = { settings.stage1Sv, settings.stage2Sv, settings.stage3Sv, settings.stage4Sv,
                settings.stage5Sv };
        double[] out = new double[raw.length];
        double previous = 0.0D;
        for (int index = 0; index < raw.length; index++) {
            double value = Double.isFinite(raw[index]) && raw[index] > previous ? raw[index] : previous;
            out[index] = value;
            previous = value;
        }
        return out;
    }

    public static int entityIntervalTicks() {
        Radiation section = section();
        int value = section == null ? 5 : section.simulation.entityIntervalTicks;
        return Math.max(1, value);
    }

    public static int worldIntervalTicks() {
        Radiation section = section();
        int value = section == null ? 5 : section.simulation.worldIntervalTicks;
        return Math.max(1, value);
    }

    public static int maxSourceRadiusM() {
        Radiation section = section();
        return section == null ? 64 : Math.max(1, section.simulation.maxSourceRadiusM);
    }

    public static int chunkVectorTtlTicks() {
        Radiation section = section();
        return section == null ? 40 : Math.max(1, section.simulation.chunkVectorTtlTicks);
    }

    public static double gyPerBqSecond() {
        Radiation section = section();
        double value = section == null ? 1.0e-16 : section.physics.gyPerBqSecond;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static double activityFloorBq() {
        Radiation section = section();
        double value = section == null ? 1.0 : section.physics.activityFloorBq;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static double worldSourceMinBq() {
        Radiation section = section();
        double value = section == null ? 1.0e8 : section.physics.worldSourceMinBq;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static double droppedItemMinBq() {
        Radiation section = section();
        double value = section == null ? 1.0e5 : section.physics.droppedItemMinBq;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static int nearFieldMaxSources() {
        Radiation section = section();
        return section == null ? 32 : Math.max(1, section.physics.nearFieldMaxSources);
    }

    public static double isotopeDecayMultiplier() {
        Radiation section = section();
        double value = section == null ? 1.0 : section.physics.isotopeDecayMultiplier;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static double staticHalfLifeYears() {
        Radiation section = section();
        double value = section == null ? 1000.0 : section.physics.staticHalfLifeYears;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static double contaminationSpreadFactor() {
        Radiation section = section();
        double value = section == null ? 1.0e-8 : section.physics.contaminationSpreadFactor;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static int chunksPerScanInterval() {
        Radiation section = section();
        int value = section == null ? 8 : section.simulation.chunksPerScanInterval;
        return Math.max(1, value);
    }

    public static int chunksPerPlayerRadius() {
        Radiation section = section();
        int value = section == null ? 4 : section.simulation.chunksPerPlayerRadius;
        return Math.max(1, Math.min(16, value));
    }

    public static boolean worldSourcesEnabled() {
        Radiation section = section();
        return section == null || section.features.worldSources;
    }

    public static boolean droppedItemRadiationEnabled() {
        Radiation section = section();
        return section == null || section.features.droppedItemRadiation;
    }

    public static boolean chunkContaminationEnabled() {
        Radiation section = section();
        return section == null || section.features.chunkContamination;
    }

    public static boolean useNuclearCraftValues() {
        Radiation section = section();
        return section != null && section.features.useNuclearCraftValues;
    }

    public static boolean rayShieldingEnabled() {
        Radiation section = section();
        return section == null || section.features.rayShielding;
    }

    public static double shieldingMaterialFactor() {
        Radiation section = section();
        double value = section == null ? 0.0045 : section.physics.shieldingMaterialFactor;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static double defaultBlockXRayMu() {
        Radiation section = section();
        double value = section == null ? 0.03 : section.physics.defaultBlockXRayMu;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static double defaultBlockNeutronMu() {
        Radiation section = section();
        double value = section == null ? 0.005 : section.physics.defaultBlockNeutronMu;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static double nuclearCraftMaxPlayerRads() {
        Radiation section = section();
        double value = section == null ? 1000.0 : section.physics.nuclearCraftMaxPlayerRads;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static double atomsPerMaterialUnit() {
        Radiation section = section();
        double value = section == null ? 6.9e17 : section.physics.atomsPerMaterialUnit;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static double inventoryAlphaPass() {
        Radiation section = section();
        double value = section == null ? 0.0 : section.physics.inventoryAlphaPass;
        return Double.isFinite(value) && value > 0.0 ? Math.min(1.0, value) : 0.0;
    }

    public static double inventoryBetaPass() {
        Radiation section = section();
        double value = section == null ? 0.2 : section.physics.inventoryBetaPass;
        return Double.isFinite(value) && value > 0.0 ? Math.min(1.0, value) : 0.0;
    }

    public static boolean medicalBridgeEnabled() {
        Radiation section = section();
        return section == null || section.features.medicalBridge;
    }

    public static double svPerFullProgression() {
        Radiation section = section();
        double value = section == null ? 8.0 : section.physics.svPerFullProgression;
        return Double.isFinite(value) && value > 0.0 ? value : 8.0;
    }

    public static boolean inventoryRadiationEnabled() {
        Radiation section = section();
        return section == null || section.features.inventoryRadiation;
    }

    public static boolean takeoverGtHazards() {
        Radiation section = section();
        return section == null || section.features.takeoverGtHazards;
    }

    /** 全局本底剂量率（Sv/h）。配置里写 µSv/h，这里换算成内部单位。 */
    public static double defaultBackgroundSvPerHour() {
        Radiation section = section();
        double microSv = section == null ? 0.1 : section.dose.defaultBackgroundMicroSvPerHour;
        if (!Double.isFinite(microSv) || microSv <= 0.0) return 0.0;
        return microSv * 1.0e-6;
    }

    public static double careerDecayPerHourSv() {
        Radiation section = section();
        double value = section == null ? 5.0e-3 : section.dose.careerDecayPerHourSv;
        return Double.isFinite(value) && value > 0.0 ? value : 0.0;
    }

    public static double maxCareerSv() {
        Radiation section = section();
        double value = section == null ? 1.0e4 : section.dose.maxCareerSv;
        return Double.isFinite(value) && value >= 1.0 ? value : 1.0e4;
    }

    public static boolean logDose() {
        Radiation section = section();
        return section != null && section.debug.logDose;
    }
}
