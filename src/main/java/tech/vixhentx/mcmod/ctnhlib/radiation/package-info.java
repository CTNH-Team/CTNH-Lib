/**
 * Radiation engine: isotopes, activity, profiles, dose and background exposure.
 *
 * <p>
 * 设计约定（对齐 Nuclear-Radiation 的物理模型，按 CTNH 的需求裁剪）：
 *
 * <ul>
 * <li><b>存量与导出量分离</b>：运行时只持有"原子数 atoms"，Bq 由 {@link Isotope#halfLifeTicks()} 现算，
 * 因此不需要每 tick 维护活度；存档里也只有原子数。</li>
 * <li><b>四通道</b>：xRay / alpha / beta / neutron 各有发射分支强度（{@link Isotope}）与品质因数
 * （{@link RadiationQuality}），吸收剂量 = Σ Bq·强度·Q·Δt。</li>
 * <li><b>剂量是唯一对外物理量</b>：{@link Dose} 只含累积 Sv 与瞬时 Sv/h，下游（GT 医疗条件、HUD、盖革）
 * 只消费它，不感知同位素。</li>
 * <li><b>本底层可插拔</b>：{@link RadiationBackground} 由各消费模块注册 provider，Lib 自身不写死任何维度
 * 或群系数值；Astral 的行星/轨道本底就是其中一个 provider。</li>
 * <li><b>Lib 不放游戏内容</b>：物品、方块、机器、HUD 文案一律留在消费模块，本包只有引擎。</li>
 * </ul>
 *
 * <p>
 * 当前阶段已实现：
 *
 * <ul>
 * <li><b>数据模型</b>：{@link BuiltinIsotopes}（43 种同位素，真实半衰期 + 四通道发射强度，附 NuclearCraft
 * 的 Rad/tick 标度）、{@link IsotopeStack} / {@link RadiationProfile}（ атом数 → Bq）、
 * {@link RadiationCompat}（NC 标度 ↔ Sv 的换算锚点）。</li>
 * <li><b>GT 关联</b>：{@link MaterialRadiationBinding} 从材料元素/合金成分自动推导同位素占比，物品经
 * {@code ChemicalHelper} + {@code TagPrefix} 含料量折算原子数；显式 {@link RadiationBindings} 优先。</li>
 * <li><b>剂量来源</b>：{@link RadiationBackground}（本底 provider 链，Astral 行星/轨道接入点）、
 * {@link RadiationInventorySource}（背包/护甲/副手）、{@link RadiationSourceRegistry}（方块/掉落物世界源 +
 * 区块 air/water/soil 污染）、{@link RadiationField}（16³ 六方向向量 + 独立 worker 线程 + TTL）。</li>
 * <li><b>屏蔽</b>：{@link ShieldingResolver} 体素 DDA + Beer–Lambert，μ 由 GT 材料 {@code getProtons()} 与
 * 含氢量自动推导。</li>
 * <li><b>后果</b>：{@link RadiationDoseStore}（实体 NBT 存 Sv + EMA 速率）、{@link RadiationSymptoms}
 * （Sv → GT CARCINOGEN 进度，8 Sv = 满进度）、{@link RadiationTakeover} +
 * {@code GTInventoryHazardMixin}（接管 GT 的物料辐射）。</li>
 * </ul>
 *
 * <p>
 * 尚未实现（后续阶段）：容器内容作为世界源、流体方块扫描、污染向邻区块扩散与雨洗、方块辐照转化、
 * 护甲五通道衰减、生涯剂量恢复（{@link RadiationDoseStore#recover} 已写好但未接线）、datapack 重载、
 * 剂量 HUD 与盖革音效。
 */
package tech.vixhentx.mcmod.ctnhlib.radiation;
