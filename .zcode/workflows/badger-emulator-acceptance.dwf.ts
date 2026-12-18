/* zcode-workflow
description: 直接在 Android 模拟器验证 Badger Den 设置导航和系统返回，保存独立验收报告、截图和语义证据。
whenToUse: 已启动 Android 模拟器并安装待验收的 Den APK；运行固定回归，无需子 Agent。
args:
  serial:
    type: string
    description: Android 模拟器序列号，例如 emulator-5554；只有一台在线模拟器时可留空。
    default: ""
*/

interface EmulatorResult {
  status: string;
  detail: string;
  output: string;
  screenshots: string[];
  device: { serial?: string; api?: string; version?: string };
  steps: { name: string; passed: boolean }[];
}

phase("在模拟器实测设置和系统返回");
const serial = typeof args.serial === "string" ? args.serial.trim() : "";
const parameters = ["-I", "-B", "tools/emulator_acceptance.py"];
if (serial) parameters.push("--serial", serial);
let result: EmulatorResult | undefined;
let problem = "";
try {
  const execution = await world.run("python", parameters, { timeoutMs: 360000, output: { tail: 16000 } });
  if (!execution.stdout.trim()) {
    problem = execution.stderr.trim().slice(0, 600) || `验收命令未生成结果，退出码 ${execution.exitCode}。`;
  } else {
    const parsed = JSON.parse(execution.stdout) as EmulatorResult;
    if (!/^\.zcode\/emulator-acceptance\/[0-9-]+$/.test(parsed.output)) {
      problem = "没有得到可打开的项目内验收记录。";
    } else if ((execution.exitCode === 0) !== (parsed.status === "通过") ||
        (execution.exitCode === 0 && (parsed.steps.length === 0 || parsed.steps.some((step) => !step.passed)))) {
      problem = "验收脚本未提供一致的检查结果。";
    } else {
      result = parsed;
      report({ runId: run.id, exitCode: execution.exitCode, ...parsed });
    }
  }
} catch (error) {
  problem = String(error).slice(0, 600);
}

if (result === undefined) {
  const conclusion = `模拟器验收受阻。${problem}`;
  await artifact.markdown("emulator-report", `# Badger 模拟器验收\n\n${conclusion}`, { title: "Badger 模拟器验收", primary: true });
  return { conclusion, findings: [], verified: [], notCovered: ["模拟器设置和系统返回"] };
}

const markdown = await files.read(`${result.output}/report.md`);
await artifact.markdown("emulator-report", markdown, { title: "Badger 模拟器验收", primary: true });
if (result.screenshots.includes("settings.png")) {
  await artifact.file("settings-screen", `${result.output}/settings.png`, { title: "设置页实际画面" });
}
if (result.screenshots.includes("ui-settings.png")) {
  await artifact.file("ui-settings-screen", `${result.output}/ui-settings.png`, { title: "UI 设置实际画面" });
}
return {
  conclusion: `${result.status}。${result.detail}`,
  findings: [],
  verified: result.steps.filter((step) => step.passed).map((step) => step.name),
  notCovered: result.status === "通过" ? ["主观视觉评价、真机与其它页面"] : [result.detail],
  evidenceDirectory: result.output,
};
