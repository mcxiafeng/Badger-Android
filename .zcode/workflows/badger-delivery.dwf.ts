/* zcode-workflow
description: 从一句需求出发，主动查项目和一手资料，按影响选择技能、澄清和测试，交付验收摘要和可追查的证据。
whenToUse: Badger Android 客户端及仓库工具的功能、修复、回归与只读验收。
args:
  requirement:
    type: string
    description: 描述希望达成的结果，可以附范围、限制和验收条件。只指定本地 Python 回归时可写「只读验收……。A1 为预期结果。A1 用
      tools.tests.test_xxx。」
    required: true
*/

interface Criterion {
  /** 稳定编号，例如 A1。 */
  id: string;
  /** 从真实入口到可观察结果，包括适用的失败或恢复条件。 */
  expected: string;
  /** 若此项需要判断实际界面的布局或观感，填 true。 */
  visual: boolean;
}

interface ResearchEvidence {
  /** 会改变本次选择或验收的具体问题。 */
  question: string;
  /** 本地事实、新查一手资料、已核对仍适用的一手证据、或未核实。 */
  status: "local" | "external" | "reuse" | "missing";
  /** 实际查询工具及检索词，或实际读取的仓库路径。复用时说明如何核对时效。 */
  method: string;
  /** 已打开的一手来源 URL 或仓库文件位置。未核实时说明失败原因。 */
  source: string;
  /** 适用版本和条件，以及此证据如何改变方案、实现或验证。 */
  decision: string;
}

interface TestBlock {
  /** 稳定且唯一的测试块编号。 */
  id: string;
  /** 此块打算验证的验收项编号。 */
  criteria: string[];
  /** python 为项目现有 unittest，den 为 Den 单测，build 为 Den 装配。 */
  kind: "python" | "den" | "build";
  /** Python 全限定测试名，或 Den 完整类名（可用 *ShortClassTest），build 留空。 */
  targets: string[];
}

type UiImpact = "none" | "verify" | "design";

interface Plan {
  /** 按 xf 的影响范围分级。 */
  level: "S0" | "S1" | "S2" | "S3";
  /** 用户目标、入口、终点和已有授权范围的一段话。 */
  goal: string;
  /** 只读调查或验收填 true。 */
  readOnly: boolean;
  /** none 为无界面影响，verify 为只验收或局部界面调整，design 为新增页面或重排信息、布局、入口。 */
  uiImpact: UiImpact;
  /** 涉及改动或关键行为的仓库相对路径。 */
  paths: string[];
  criteria: Criterion[];
  blocks: TestBlock[];
  /** 方案、UI 选型或验收依赖外部事实时填 true。用户要求查外部资料也填 true。 */
  needsExternalResearch: boolean;
  /** 只保留会改变选择的实际查询结果或未核实项。 */
  research: ResearchEvidence[];
  /** 只填阻碍实施的实质待决问题或缺少关键条件。 */
  blockers: string[];
}

interface UiPreview {
  /** 已查看的实际页面或同类 Badger 页面、复用组件及其证据路径。 */
  reference: string;
  /** 待实施布局的本机渲染样稿及正常、极端内容场景的可打开证据。 */
  rendered: string;
  /** 证据指向的实际布局决定与本次验收项，不重复业务方案。 */
  layout: string;
  /** 每个实际采用的 UI Skill 的名称、读取方式和设计决定，附样稿证据。无法读取则说明原因。 */
  skillUses: string[];
}

interface UiDesignReview {
  outcome: "PASSED" | "FAILED" | "BLOCKED";
  /** 亲自查看的页面、样稿、内容条件及影响结论的理由；缺图或无法查看写具体阻塞。 */
  evidence: string;
}

interface Work {
  /** 本轮实际改动的仓库相对路径，含新文件，纯验收留空。 */
  paths: string[];
  /** 实际检查过的无用代码和重复逻辑，或证据引用。 */
  cleanup: string[];
  /** 测试块之外已经执行的观察，注明验收项、方式、环境、结果和证据位置。 */
  observations: string[];
  /** 无法实现或验证的具体事项及原因。 */
  blockers: string[];
  /** 修复后经实际影响分析可沿用结果的测试块编号；无法证明无影响时留空。 */
  reusableBlocks: string[];
}

interface Check {
  ids: string[];
  command: string;
  outcome: "PASSED" | "FAILED" | "BLOCKED";
  evidence: string;
}

type EvidenceKind = "visual" | "interaction" | "semantics" | "state" | "data" | "logs" | "test" | "static";

interface Coverage {
  id: string;
  outcome: "PASSED" | "FAILED" | "BLOCKED";
  evidence: string;
  /** 只列已取得的证据。visual 限实际渲染截图或目视，static 限源码或文档。 */
  kinds: EvidenceKind[];
  /** 视觉项填写实际观察所用的最终 APK 或渲染版本及设备；其他项留空。 */
  renderedVersion: string;
}

interface Review {
  /** 每个验收编号恰好一条，结论指向最终版本的实际证据。 */
  coverage: Coverage[];
  /** 若有实质问题，写明位置、实际影响、证据、是否影响 UI 验收，以及是否在授权内可修。 */
  findings: { where: string; what: string; evidence: string; ui: boolean; repairable: boolean }[];
  /** 已通过且能确认不受拟议修复影响的测试块编号。 */
  reusableBlocks: string[];
  /** UI Skills 的实际读取方式、应用的规则和结论证据。读取失败说明原因，非 UI 任务留空。 */
  uiSkillUses: string[];
  /** 实际应用的其他技能、MCP 或来源与本次验收的关联，未使用则为空。 */
  sources: string[];
}

const pythonTarget = /^tools\.tests\.test_[a-z_0-9]+(?:\.[A-Za-z_][A-Za-z_0-9]*){0,2}$/;

function explicitPythonAcceptance(requirement: string): Plan | undefined {
  if (!requirement.startsWith("只读验收") || /联网|搜索|调研|官方|一手|选型|研究|外部|界面|截图|MCP|Context7|Anysearch|Grill\s*-?\s*Me/i.test(requirement)) return undefined;
  const criteria = [...requirement.matchAll(/\b(A\d+)\s*(?:为|=)\s*([^。；;，\n]+)/g)]
    .map((match) => ({ id: match[1], expected: match[2].trim(), visual: false }));
  const blocks: TestBlock[] = [...requirement.matchAll(/\b(A\d+)\s*(?:用|合并)\s*([^。；;，\n]+)/g)]
    .map((match) => ({
      id: `test-${match[1]}`, criteria: [match[1]], kind: "python",
      targets: match[2].trim().split(/\s*(?:与|和|、|,)\s*/).map((target) => target.replace(/^`|`$/g, "")),
    }));
  if (criteria.length === 0 || blocks.length !== criteria.length ||
      criteria.some((item) => blocks.filter((block) => block.criteria[0] === item.id).length !== 1) ||
      blocks.some((block) => block.targets.some((target) => !pythonTarget.test(target)))) return undefined;
  return { level: "S0", goal: criteria.map((item) => item.expected).join("、"), readOnly: true, uiImpact: "none", paths: [], criteria, blocks, needsExternalResearch: false, research: [], blockers: [] };
}

function researchIssues(plan: Plan): string[] {
  const issues: string[] = [];
  for (const item of plan.research) {
    const complete = [item.question, item.method, item.source, item.decision].every((value) => value.trim().length > 0);
    const external = item.status === "external" || item.status === "reuse";
    if (!complete || (external && !/^https:\/\/[^\s]+/.test(item.source.trim()))) {
      issues.push(`调研缺少可核对的工具、来源或决定依据：${item.question}`);
    } else if (item.status === "missing") {
      issues.push(`待核实：${item.question}。${item.source}`);
    }
  }
  if (plan.needsExternalResearch && !plan.research.some((item) => item.status === "external" || item.status === "reuse")) {
    issues.push("本次选择依赖外部事实，但缺少已核对的一手来源。");
  }
  return issues;
}

function coverageIssues(criteria: Criterion[], coverage: Coverage[]): string[] {
  const issues: string[] = [];
  for (const item of criteria) {
    const entries = coverage.filter((entry) => entry.id === item.id);
    if (entries.length !== 1 || entries[0].evidence.trim().length === 0) {
      issues.push(`${item.id} 缺少唯一的独立复核证据`);
      continue;
    }
    const entry = entries[0];
    if (entry.outcome !== "PASSED") continue;
    if (entry.kinds.length === 0) issues.push(`${item.id} 缺少已取得的证据类别`);
    if (!item.visual) continue;
    if (entry.renderedVersion.trim().length === 0 || !entry.kinds.includes("visual")) {
      issues.push(`${item.id} 缺少最终版本的实际渲染证据`);
    }
    if (!entry.kinds.some((kind) => ["interaction", "semantics", "state", "data", "logs"].includes(kind))) {
      issues.push(`${item.id} 缺少最终版本的实际交互、语义或状态证据`);
    }
  }
  return issues;
}

const requirement = typeof args.requirement === "string" ? args.requirement.trim() : "";
if (requirement.length === 0) throw new Error("请输入 Badger 需求和预期结果。");
const explicitPlan = explicitPythonAcceptance(requirement);

const limits = `按用户原话确定范围。遵循工作区、客户端 AGENTS.md 与受影响目录规则。UI 先读 docs/ui-spec.md 和工作区页面、策略、组件及验收门禁。视觉可用实际渲染截图或目视，行为还须看交互、语义、状态、数据或日志；截图使用测试或脱敏资料。相机/NFC 结论注明设备证据。保护隐私、权限、Room 兼容及用户原有改动，提交、推送、发布按用户授权处理。`;
const methods = `先用 rg 查当前入口、信息、状态、调用方和现有测试。模糊需求、UI 与其它有实质取舍的选型，主动查当下可适用的一手资料与成熟做法，再把证据映射到实际选择。框架/API 用 Context7 核对项目版本；外部设计或实时事实用 Anysearch 搜索并打开一手正文，按工具要求反馈。用户指定工具必须实际尝试，失败说明影响；用户要求不联网则遵守。仓库即可判断的机械小修可只查本地事实。复用一手证据前核对版本、场景和时效。仅提交影响决定的证据。按需加载 furxiafeng-feature-design、furxiafeng-research-and-decisions、furxiafeng-ui-design 与 furxiafeng-project-management。`;
const clarify = `调研后仅升级会改变本轮已授权目标、关键行为、数据或权限，且无法由现有规则解决的决定。带证据、推荐与选项请主会话主动发起 Grill Me。集中提问并沿用已确认的答案。只读任务按现行行为记录范围外的例外，常规可逆细节自行处理。工具能力不足时写明具体阻塞。`;
const loadUiSkills = `先看本机会话的可用 Skills，优先加载用户点名的 Skill，再按问题补足本阶段所需内容。移动布局、触控和表单使用 mobile-app-design-mastery。涉及明显的版式、信息层级、大字号或安全区问题时，用 apple-design 的相关 HIG 基础作为独立参考，Android 组件和行为以 Badger/Miuix 为准。探索新视觉方向或评审模板感时考虑 distinctive-ai-design。在自己的会话里实际调用 Skill 工具；同一会话已加载可复用。工具不可用时读取对应 SKILL.md，仍不可读就记录原因。记录真实读取方式、实际采用的规则和关联的设计决定或验证证据。`;
const worker = agent("需求与实施", "负责理解原始需求、核对仓库事实和单线实施。只读阶段仅读直接关联路径，找到足以决策的证据后结束。关键问题带文件位置或一手来源。遇到需要用户决定的实质问题时升级。");

phase("核对需求、规则与验收范围");
const [initial, commits] = await Promise.all([git.status(), git.log(1)]);
const base = commits[0]?.hash ?? "未知";
const userPaths = [...new Set([...initial.staged, ...initial.unstaged, ...initial.untracked])];
const situation = `原始需求：${requirement}\n基线：${base}，分支 ${initial.branch ?? "detached"}。已有本地改动：${userPaths.join("、") || "无"}。`;
let plan = explicitPlan;
if (plan === undefined) {
  plan = await worker.ask<Plan>(`${situation}\n${limits}\n${methods}\n${clarify}\n只读勘查并给出最小可验证方案。按用户授权的范围定级，S3 要有完整跨模块流程或契约风险；同一入口路径涉及多个文件不足以升级。如果需求涉及界面，${loadUiSkills} 此处使用 furxiafeng-ui-design，把应用到本轮设计选择的条目写进 research。界面任务按实际影响选 uiImpact。新增页面、重排布局、信息层级或入口选 design；只读视觉验收和局部 UI 修改选 verify。所有受影响画面列 visual=true 的验收项。布局项拆到可观察场景：常规态、实际需要的长内容和大字号窄屏、键盘和导航遮挡、以及受影响的主题、横屏或宽屏，避免将多种状态藏在一句「正常显示」。S2/S3 核对范围内的入口、状态、失败恢复和角色交接。选择实际存在的测试。选型所需的一手证据查不到时记为 missing；运行、视觉及设备条件列进验收项。`);
}

if (plan.level !== "S0" && plan.blockers.length === 0) {
  phase("独立核对方案与验收缺口");
  const reviewPrompt = `${situation}\n${limits}\n只读，直接查相关项目文件。现方案：${JSON.stringify(plan)}。仅返回影响交付的具体缺口、证据位置与验收建议，找不到则返回空数组。不要运行脚本将运行的测试，不要重复已查证的外部问题。`;
  const testReview = agent("测试范围复核").ask<string[]>(`${reviewPrompt}\n核对现有测试与断言是否覆盖验收项。直接查页面及原始需求，指出 uiImpact 或视觉场景被漏判的情况。`);
  const journeyReview = plan.level === "S2" || plan.level === "S3"
    ? agent("业务路径复核").ask<string[]>(`${reviewPrompt}\n找遗漏的入口、状态、用户结果和恢复。`) : [];
  const scopeReview = plan.level === "S2" || plan.level === "S3"
    ? agent("工程影响复核").ask<string[]>(`${reviewPrompt}\n找漏掉的共享调用方、数据、环境与兼容影响。`) : [];
  const contractsReview = plan.level === "S3"
    ? agent("集成与权限复核").ask<string[]>(`${reviewPrompt}\n查跨模块契约、交接、权限和集成验证。`) : [];
  // 汇集各视角的缺口后只修订一次。
  const feedback = (await Promise.all([testReview, journeyReview, scopeReview, contractsReview])).flat();
  if (feedback.length > 0) {
    plan = await worker.ask<Plan>(`按原始需求处理这些有依据的方案缺口：${JSON.stringify(feedback)}。保留有效验收项、测试块与调研记录，缺少一手证据则补查。${clarify} 只返回修订后的方案，当前不改文件。`);
  }
}

let work: Work = { paths: [], cleanup: [], observations: [], blockers: [], reusableBlocks: [] };
let checks: Check[] = [];
let review: Review = { coverage: [], findings: [], reusableBlocks: [], uiSkillUses: [], sources: [] };
const scopeIssues = [...plan.blockers];
if (plan.criteria.length === 0 || new Set(plan.criteria.map((item) => item.id)).size !== plan.criteria.length) {
  scopeIssues.push("需要非空、编号唯一的验收项。");
}
if (new Set(plan.blocks.map((block) => block.id)).size !== plan.blocks.length ||
    plan.blocks.some((block) => block.id === "diff" || block.criteria.length === 0 || block.criteria.some((id) => !plan.criteria.some((item) => item.id === id)))) {
  scopeIssues.push("测试块需要唯一编号，并引用真实验收项。");
}
if (plan.uiImpact !== "none" && !plan.criteria.some((item) => item.visual)) {
  scopeIssues.push("界面任务缺少可观察的视觉验收项。");
}
const evidenceIssues = researchIssues(plan);
report({ runId: run.id, research: plan.research, evidenceIssues });

let uiPreview: UiPreview | undefined;
let uiDesignReview: UiDesignReview | undefined;
if (!plan.readOnly && plan.uiImpact === "design" && scopeIssues.length === 0 && evidenceIssues.length === 0) {
  phase("先看布局样稿再写页面");
  uiPreview = await worker.ask<UiPreview>(`${situation}\n${limits}\n${loadUiSkills} 此处使用 furxiafeng-ui-design，并按上述选择补充专项 Skill，将逐项记录写入 skillUses。对照实际页面与已有组件，先做最小可渲染的布局样稿。保留能直接核看的本机证据，把本次关键内容放进真实页面上下文，至少观察常规态和验收项涉及的长内容、窄屏或大字号、导航栏及键盘。样稿可用项目已有预览或本机临时原型，先验证信息层级、主动作、视觉密度与边界占用。产物只写本机验收目录或临时目录，当前不改业务代码。不能渲染就写明原因。验收计划 ${JSON.stringify(plan.criteria)}。`);
  uiDesignReview = await agent("页面布局复核", "独立目视页面与样稿，指出会在真实内容或尺寸下失效的设计。")
    .ask<UiDesignReview>(`${situation}\n${limits}\n亲自打开现有页面和样稿证据，按实际内容、长值、约定视口和页面动线核对层级、间距、组件和主操作。截图或目视证据不可取时判 BLOCKED，有实际缺陷判 FAILED。只读。方案 ${JSON.stringify(uiPreview)}。验收场景 ${JSON.stringify(plan.criteria)}。`);
  report({ runId: run.id, uiPreview, uiDesignReview });
  const previewComplete = [uiPreview.reference, uiPreview.rendered, uiPreview.layout, uiDesignReview.evidence]
    .every((value) => value.trim().length > 0);
  if (uiDesignReview.outcome !== "PASSED" || !previewComplete) {
    scopeIssues.push(`界面设计预演${uiDesignReview.outcome === "FAILED" ? "未通过" : "证据不足"}。${uiDesignReview.evidence}`);
  }
}

function testOutcome(output: string): boolean {
  const count = /^Ran (\d+) tests? in /m.exec(output);
  return count !== null && Number(count[1]) > 0 && /^OK\s*$/m.test(output);
}

const gradleLauncher = [
  "import os, subprocess, sys",
  "from pathlib import Path",
  "windows = os.name == 'nt'",
  "wrapper = 'gradlew.bat' if windows else './gradlew'",
  "launcher = [str(Path(os.environ['SystemRoot']) / 'System32' / 'cmd.exe'), '/d', '/c'] if windows else ['sh']",
  "print('Gradle launcher:', wrapper, *sys.argv[1:], flush=True)",
  "sys.exit(subprocess.run([*launcher, wrapper, *sys.argv[1:]]).returncode)",
].join("\n");

async function runBlock(block: TestBlock): Promise<Check> {
  const ids = [block.id];
  let command: string = block.kind;
  try {
    if (block.kind === "python") {
      if (block.targets.length === 0 || block.targets.some((target) => !pythonTarget.test(target))) {
        return { ids, command, outcome: "BLOCKED", evidence: "需要存在的 tools.tests 测试模块、类或方法。" };
      }
      const parameters = ["-B", "-m", "unittest", ...block.targets, "-q"];
      command = `python ${parameters.join(" ")}`;
      const result = await world.run("python", parameters, { timeoutMs: 180000, output: { tail: 4000 } });
      const output = `${result.stdout}\n${result.stderr}`;
      const passed = result.exitCode === 0 && testOutcome(result.stderr);
      return { ids, command, outcome: passed ? "PASSED" : "FAILED", evidence: `退出码 ${result.exitCode}\n${output.trim().split("\n").slice(passed ? -4 : -18).join("\n")}` };
    }
    if (block.kind === "den" && (block.targets.length === 0 || block.targets.some((target) => !/^(?:[A-Za-z_]\w*\.)*[A-Za-z_]\w*$|^\*[A-Za-z_]\w*$/.test(target)))) {
      return { ids, command, outcome: "BLOCKED", evidence: "需要明确的 Den 测试类。" };
    }
    const parameters = [block.kind === "den" ? ":app:testDenUnitTest" : ":app:assembleDen", "--console=plain"];
    if (block.kind === "den") {
      parameters.push("--rerun");
      for (const target of block.targets) parameters.push("--tests", target);
    }
    command = `Gradle Wrapper ${parameters.join(" ")}`;
    const result = await world.run("python", ["-I", "-B", "-c", gradleLauncher, ...parameters], { timeoutMs: 900000, output: { tail: 5000 } });
    const output = `${result.stdout}\n${result.stderr}`;
    const tail = output.trim().split("\n").slice(-20).join("\n");
    if (result.exitCode !== 0 || !/^BUILD SUCCESSFUL\b/m.test(output)) {
      return { ids, command, outcome: "FAILED", evidence: `退出码 ${result.exitCode}\n${tail}` };
    }
    if (block.kind === "build") return { ids, command, outcome: "PASSED", evidence: `退出码 0\n${tail}` };
    if (!/^> Task :app:testDenUnitTest\r?$/m.test(output)) {
      return { ids, command, outcome: "BLOCKED", evidence: `本次日志未能确认测试任务执行。\n${tail}` };
    }
    const junit = await world.run("python", ["-I", "-B", "-c", [
      "from fnmatch import fnmatchcase", "from pathlib import Path", "from sys import argv", "from xml.etree.ElementTree import parse",
      "suites = [parse(file).getroot() for file in Path('app/build/test-results/testDenUnitTest').glob('TEST-*.xml')]",
      "totals = {key: sum(int(suite.get(key, 0)) for suite in suites) for key in ('tests', 'failures', 'errors', 'skipped')}",
      "missing = [target for target in argv[1:] if not any(fnmatchcase(suite.get('name', ''), target) and int(suite.get('tests', 0)) for suite in suites)]",
      "print(totals, 'missing:', missing)", "raise SystemExit(int(not totals['tests'] or bool(missing) or any(totals[key] for key in ('failures', 'errors', 'skipped'))))",
    ].join("\n"), ...block.targets], { timeoutMs: 30000, output: { tail: 1000 } });
    return { ids, command, outcome: junit.exitCode === 0 ? "PASSED" : "FAILED", evidence: `Gradle 退出码 0，JUnit XML 退出码 ${junit.exitCode}\n${junit.stdout}${junit.stderr}\n${tail}` };
  } catch (error) {
    return { ids, command, outcome: "BLOCKED", evidence: String(error).slice(0, 2000) };
  }
}

if (scopeIssues.length === 0 && (plan.readOnly || evidenceIssues.length === 0)) {
  if (explicitPlan === undefined && evidenceIssues.length === 0) {
    phase("实施并检查受影响路径");
    work = await worker.ask<Work>(`${situation}\n${limits}\n执行方案：${JSON.stringify(plan)}。${uiPreview ? `已复核的布局样稿：${JSON.stringify(uiPreview)}。` : ""}${plan.readOnly ? "执行需要的只读观察。" : "单线实施要保护已有改动。需要并行实施时隔离工作树、测试数据和进程，先集成到本轮运行的工作树再做脚本测试。按实际差异做局部清理。"} 用 furxiafeng-delivery-sequence 和 furxiafeng-behavior-verification 执行测试块之外的必要验证。S2/S3 按最终集成版本重走验收路径。提交实际证据和具体阻塞。脚本负责自动测试。`);
  }

  for (let round = 1; round <= 2; round += 1) {
    if (plan.readOnly && work.paths.length > 0) {
      work.blockers.push("只读任务出现改动记录，需核对归属后再验收。");
      break;
    }
    if (!plan.readOnly && work.blockers.length > 0) break;
    if (round > 1 && work.blockers.length > 0) break;
    phase("分块执行测试并记录退出结果");
    const retained = checks.filter((check) => check.outcome === "PASSED" && check.ids.every((id) =>
      id !== "diff" && work.reusableBlocks.includes(id) && review.reusableBlocks.includes(id)));
    const pending = plan.blocks.filter((block) => !retained.some((check) => check.ids.includes(block.id)));
    // 已有 Python 测试使用独立临时数据。Gradle 块共用产物，逐个验证并立即记录。
    const python = pending.filter((block) => block.kind === "python");
    const gradle = pending.filter((block) => block.kind !== "python");
    const pythonChecks = await Promise.all(python.map(async (block) => {
      const result = await runBlock(block);
      report({ runId: run.id, round, ...result });
      return result;
    }));
    checks = [...retained, ...pythonChecks];
    for (const check of retained) report({ runId: run.id, round, reused: true, ...check });
    for (const block of gradle) {
      const result = await runBlock(block);
      checks.push(result);
      report({ runId: run.id, round, ...result });
    }
    if (work.paths.length > 0) {
      const command = "git diff --check HEAD -- <本轮已跟踪路径>";
      let result: Check;
      try {
        const check = await world.run("git", ["--literal-pathspecs", "diff", "--check", "HEAD", "--", ...work.paths], { output: { tail: 2000 } });
        result = { ids: ["diff"], command, outcome: check.exitCode === 0 ? "PASSED" : "FAILED", evidence: `退出码 ${check.exitCode}\n${check.stdout}${check.stderr}` };
      } catch (error) {
        result = { ids: ["diff"], command, outcome: "BLOCKED", evidence: String(error).slice(0, 2000) };
      }
      checks.push(result);
      report({ runId: run.id, round, ...result });
    }

    phase("独立验收最终版本");
    const verifier = agent(`验收复核·${round}`, "独立查实最终结果。只读。直接核对原始需求、最终代码和执行证据，找会造成错误交付的缺口。");
    review = await verifier.ask<Review>(`${situation}\n${limits}\n按 furxiafeng-solution-review 与 furxiafeng-test-quality-review 核对可观察结果。若有视觉验收项或实际涉及 UI，${loadUiSkills} 此处使用 furxiafeng-ui-design 与 furxiafeng-behavior-verification，分别核对语义、层级、冗余与实际用户旅程，在 uiSkillUses 填写各自的实际应用记录。验收计划 ${JSON.stringify(plan)}。实施交接 ${JSON.stringify(work)}。本轮实测 ${JSON.stringify(checks)}。只读定位验收项涉及的现有断言和最终差异。核对调研记录是否支持实际选型。复用有效的一手证据，只有未解的验收问题才补查；实际调用及来源写入 sources。测试由脚本执行，无需复跑。coverage 引用命令编号、断言或观察位置并填写 kinds，区分模拟和实际设备。发现页面、控件或布局变更没有视觉验收项时，提交 ui=true 的发现。视觉项亲自打开最终候选实际渲染，对照已复核样稿（若有），注明 APK/渲染版本、设备、字体、主题与各约定状态的观察证据。操作关键路径并核对交互、语义、关键状态或结果。重点查看长文、导航与键盘实际占屏、重复或缺失的读屏标签，以及控件层级和可达性。确认的视觉或交互缺陷填 FAILED 并提交 ui=true 的发现；缺最终版本或对应场景证据填 BLOCKED。单测、截图文件存在或静态预警清空均不足以判交付通过。布局样稿 ${JSON.stringify(uiPreview ?? null)}。`);
    report({ runId: run.id, round, coverage: review.coverage, findings: review.findings, uiSkillUses: review.uiSkillUses });
    if (round === 2 || plan.readOnly || !review.findings.some((finding) => finding.repairable)) break;

    phase("修复已证实的问题");
    work = await worker.ask<Work>(`仍以原始范围为限，处理证据明确且可复现的问题：${JSON.stringify(review.findings.filter((finding) => finding.repairable))}。相关测试证据：${JSON.stringify(checks.filter((check) => check.outcome !== "PASSED"))}。不要无因重试，不得削弱测试。返回完整的本轮改动路径，并重新观察被修复影响的验收路径。`);
  }
}

function shortText(value: string, limit: number): string {
  const line = value.replace(/\s+/g, " ").trim();
  return line.length > limit ? `${line.slice(0, limit - 1)}…` : line;
}

function criterionOutcome(item: Criterion, coverage: Coverage[]): Coverage["outcome"] {
  if (coverageIssues([item], coverage).length > 0) return "BLOCKED";
  return coverage.find((entry) => entry.id === item.id)?.outcome ?? "BLOCKED";
}

function uiOutcome(plan: Plan, review: Review): Check["outcome"] | "NOT_APPLICABLE" {
  const visual = plan.criteria.filter((item) => item.visual);
  if (review.findings.some((finding) => finding.ui)) return "FAILED";
  if (visual.length === 0) return plan.uiImpact === "none" ? "NOT_APPLICABLE" : "BLOCKED";
  const outcomes = visual.map((item) => criterionOutcome(item, review.coverage));
  if (outcomes.includes("FAILED")) return "FAILED";
  return outcomes.every((outcome) => outcome === "PASSED") ? "PASSED" : "BLOCKED";
}

const uiLabels = { PASSED: "UI 验收通过", FAILED: "UI 验收不通过", BLOCKED: "UI 验收证据不足" };

function renderAcceptanceSummary(plan: Plan, review: Review, checks: Check[], blockers: string[], complete: boolean, skillUses: string[]): string {
  const outcomes = plan.criteria.map((item) => ({ item, status: criterionOutcome(item, review.coverage) }));
  const passed = outcomes.filter((item) => item.status === "PASSED").length;
  const failed = outcomes.filter((item) => item.status === "FAILED").length;
  const verifiedChecks = checks.filter((item) => item.outcome === "PASSED").length;
  const pending = outcomes.filter((item) => item.status === "BLOCKED");
  const ui = uiOutcome(plan, review);
  const findings = [...review.findings.filter((item) => item.ui), ...review.findings.filter((item) => !item.ui)];
  return [
    "# Badger 验收摘要", "", `**${complete ? "验收通过" : "验收未通过或尚未验证完整"}**`, "",
    shortText(plan.goal, 140), "",
    `验收项 ${passed}/${outcomes.length} 通过，${failed} 项失败，${pending.length} 项待验证。${checks.length ? `自动检查 ${verifiedChecks}/${checks.length} 块通过。` : "本轮无自动检查结果。"}`,
    ...(ui === "NOT_APPLICABLE" ? [] : ["", `**${uiLabels[ui]}**`]),
    ...(skillUses.length ? ["", "## UI Skills 应用", "", ...skillUses.map((item) => `- ${shortText(item, 160)}`)] :
      ui === "NOT_APPLICABLE" ? [] : ["", "本轮没有可核对的 UI Skill 应用记录。"]),
    ...(findings.length ? ["", "## 主要发现", "", ...findings.slice(0, 3).map((item) => `- ${shortText(item.what, 95)}`)] : []),
    ...(blockers.length || pending.length ? ["", "## 还需要验证", "",
      ...blockers.slice(0, 2).map((item) => `- ${shortText(item, 95)}`),
      ...pending.slice(0, 3).map(({ item }) => `- ${item.id} ${shortText(item.expected, 95)}`),
    ] : []),
    "", "逐项结果、完整发现、命令输出和调研来源见「Badger 验收证据」。",
  ].join("\n");
}

const blockers = [...scopeIssues, ...evidenceIssues, ...work.blockers];
const notCovered = [...blockers, ...coverageIssues(plan.criteria, review.coverage),
  ...review.coverage.filter((item) => item.outcome !== "PASSED").map((item) => `${item.id} ${item.outcome} ${item.evidence}`),
  ...checks.filter((item) => item.outcome !== "PASSED").map((item) => `${item.ids.join("、")} ${item.outcome}`)];
const verified = checks.filter((item) => item.outcome === "PASSED").map((item) => `${item.ids.join("、")} ${item.command}`);
const ui = uiOutcome(plan, review);
const complete = notCovered.length === 0 && review.findings.length === 0 && (ui === "PASSED" || ui === "NOT_APPLICABLE");
const outcome = complete ? "验收通过" : "验收未通过或仍有未验证项";
const conclusion = `${outcome}。${ui === "NOT_APPLICABLE" ? "" : `${uiLabels[ui]}。`}${plan.goal}`;
const uiSkillUses = [...new Set([...(uiPreview?.skillUses ?? []), ...review.uiSkillUses].map((item) => item.trim()).filter(Boolean))];
const evidence = [
  "# Badger 验收证据", "", `运行 ${run.id} · 源码基线 ${base}`, "",
  ...(uiPreview && uiDesignReview ? ["## 布局设计预演", "", uiPreview.reference, uiPreview.rendered, uiPreview.layout,
    `独立复核 ${uiDesignReview.outcome}。${uiDesignReview.evidence}`, ""] : []),
  "## 逐项验收", "", ...plan.criteria.map((item) => {
    const entry = review.coverage.find((candidate) => candidate.id === item.id);
    const version = item.visual && entry?.renderedVersion ? `\n  渲染版本与设备 ${entry.renderedVersion}` : "";
    return `- **${item.id} ${criterionOutcome(item, review.coverage)}** ${item.expected}\n  ${entry?.evidence ?? "待验证"}${version}`;
  }),
  "", "## 命令与实际结果", "", ...checks.map((item) => `- ${item.outcome} \`${item.command}\`\n\n\`\`\`text\n${item.evidence}\n\`\`\``),
  ...(uiSkillUses.length ? ["", "## UI Skills 应用证据", "", ...uiSkillUses.map((item) => `- ${item}`)] : []),
  "", "## 调研与实际观察", "",
  ...plan.research.map((item) => `- ${item.question} · ${item.status} · ${item.method}。${item.decision} ${item.source}`),
  ...[...new Set([...review.sources, ...work.observations, ...work.cleanup])].map((item) => `- ${item}`),
  "", "## 完整发现与阻塞", "", `本轮改动 ${work.paths.join("、") || "无"}。`, "",
  ...[...blockers, ...coverageIssues(plan.criteria, review.coverage)].map((item) => `- ${item}`),
  ...review.findings.map((item) => `- ${item.where} ${item.what}。${item.evidence}`),
].join("\n");
await artifact.markdown("badger-evidence", evidence, { title: "Badger 验收证据" });
await artifact.markdown("badger-acceptance", renderAcceptanceSummary(plan, review, checks, blockers, complete, uiSkillUses), { title: "Badger 验收摘要", primary: true });
return { conclusion, findings: review.findings, verified, notCovered };
