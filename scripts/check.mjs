#!/usr/bin/env node
// check.mjs — XiaoFanDianShang 的统一「绿」标准。
// 当前覆盖：仓库与目录骨架结构、项目技能 frontmatter、技能同步一致性、OpenSpec 官方技能存在性、OpenSpec 严格校验、
// 应用质量门（真实执行 lint / typecheck / Vitest 测试（含测试计数与跳过校验）/ build）。

import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync } from 'node:fs';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const MARKER = '.project-skill.json';

// 应用质量门已按 change add-todo-module 接入真实 lint / typecheck / test / build。
// 只要 src/、tests/、config/、resources/ 出现真实应用文件而本开关仍为 false，check 就会失败。
const APPLICATION_GATES_READY = true;
const APPLICATION_ROOTS = ['src', 'tests', 'config', 'resources'];

const PROJECT_SKILLS = [
  'brainstorming',
  'executing-plans',
  'receiving-code-review',
  'requesting-code-review',
  'systematic-debugging',
  'test-driven-development',
  'using-superpowers',
  'verification-before-completion',
  'writing-plans',
];

const OFFICIAL_OPENSPEC_SKILLS = [
  'openspec',
  'openspec-explore',
  'openspec-propose',
  'openspec-apply-change',
  'openspec-update-change',
  'openspec-sync-specs',
  'openspec-archive-change',
];

const REQUIRED_FILES = [
  'AGENTS.md',
  'README.md',
  'package.json',
  'package-lock.json',
  '.gitignore',
  '.gitattributes',
  '.editorconfig',
  'openspec/config.yaml',
  'openspec/specs/.gitkeep',
  'openspec/changes/archive/.gitkeep',
  'harness/README.md',
  'harness/env.md',
  'harness/commands.md',
  'harness/feedback.md',
  'harness/guardrails.md',
  'skills/README.md',
  'skills/UPSTREAM-LICENSE.md',
  'docs/workflow.md',
  'docs/project-structure.md',
  'src/README.md',
  'tests/README.md',
  'tests/unit/.gitkeep',
  'tests/integration/.gitkeep',
  'tests/e2e/.gitkeep',
  'tests/fixtures/.gitkeep',
  'config/README.md',
  'resources/README.md',
  'resources/static/.gitkeep',
  'resources/templates/.gitkeep',
  'resources/data/.gitkeep',
  'scripts/check.mjs',
  'scripts/sync-skills.mjs',
  '.github/workflows/ci.yml',
];

let failures = 0;

const rel = (absolutePath) => path.relative(ROOT, absolutePath).split(path.sep).join('/');
const ok = (message) => console.log(`  [ok]   ${message}`);
const info = (message) => console.log(`  [info] ${message}`);
const fail = (message) => {
  failures += 1;
  console.log(`  [FAIL] ${message}`);
};
const section = (title) => console.log(`\n== ${title} ==`);

function isDirectory(absolutePath) {
  try {
    return statSync(absolutePath).isDirectory();
  } catch {
    return false;
  }
}

function listFiles(dir) {
  const files = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    if (entry.name === MARKER) continue;
    const absolutePath = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      files.push(...listFiles(absolutePath).map((file) => path.join(entry.name, file)));
    } else {
      files.push(entry.name);
    }
  }
  return files.map((file) => file.split(path.sep).join('/')).sort();
}

// 应用目录中的 README.md 与 .gitkeep 只是结构占位，不算真实应用文件。
function listApplicationFiles(relativeRoot) {
  const absoluteRoot = path.join(ROOT, relativeRoot);
  if (!isDirectory(absoluteRoot)) return [];
  return listFiles(absoluteRoot)
    .filter((file) => file !== 'README.md' && file !== '.gitkeep' && !file.endsWith('/.gitkeep'))
    .map((file) => `${relativeRoot}/${file}`);
}

const applicationFiles = APPLICATION_ROOTS.flatMap((relativeRoot) => listApplicationFiles(relativeRoot));

function parseFrontmatter(text) {
  const normalized = text.replace(/^\uFEFF/, '');
  const match = normalized.match(/^---\r?\n([\s\S]*?)\r?\n---\r?\n/);
  if (!match) return null;
  const body = match[1];
  const nameMatch = body.match(/^name:\s*(.+?)\s*$/m);
  const descriptionMatch = body.match(/^description:\s*(.+?)\s*$/m);
  const unquote = (value) =>
    value && ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith("'") && value.endsWith("'")))
      ? value.slice(1, -1)
      : value;
  return {
    name: unquote(nameMatch?.[1]),
    description: unquote(descriptionMatch?.[1]),
    hasBody: normalized.slice(match[0].length).trim().length > 0,
  };
}

function compareTrees(sourceDir, targetDir) {
  if (!isDirectory(targetDir)) return '目录不存在';
  const sourceFiles = listFiles(sourceDir);
  const targetFiles = listFiles(targetDir);
  if (sourceFiles.join('\n') !== targetFiles.join('\n')) return '文件清单不一致';
  for (const file of sourceFiles) {
    const source = readFileSync(path.join(sourceDir, file));
    const target = readFileSync(path.join(targetDir, file));
    if (!source.equals(target)) return `${file} 内容不一致`;
  }
  return null;
}

// ---------------------------------------------------------------------------
section('1. 关键文件与目录存在');
// ---------------------------------------------------------------------------
for (const file of REQUIRED_FILES) {
  const absolutePath = path.join(ROOT, file);
  if (existsSync(absolutePath)) ok(file);
  else fail(`缺失: ${file}`);
}
if (applicationFiles.length === 0) {
  info('src/、tests/、config/、resources/ 当前仅为 README / .gitkeep 空骨架，尚无应用文件');
} else {
  info(`应用目录当前包含 ${applicationFiles.length} 个非占位文件`);
}

// ---------------------------------------------------------------------------
section('2. 项目技能（skills/）格式与同步一致性');
// ---------------------------------------------------------------------------
const skillsDir = path.join(ROOT, 'skills');
const canonicalSkills = isDirectory(skillsDir)
  ? readdirSync(skillsDir, { withFileTypes: true })
      .filter((entry) => entry.isDirectory())
      .map((entry) => entry.name)
      .sort()
  : [];

for (const expected of PROJECT_SKILLS) {
  if (!canonicalSkills.includes(expected)) fail(`缺少项目技能目录: skills/${expected}/`);
  if (!existsSync(path.join(skillsDir, expected, 'SKILL.md'))) fail(`缺少技能正文: skills/${expected}/SKILL.md`);
}

for (const name of canonicalSkills) {
  const skillDir = path.join(skillsDir, name);
  const skillFile = path.join(skillDir, 'SKILL.md');
  if (!existsSync(skillFile)) {
    fail(`skills/${name}/ 缺少 SKILL.md`);
    continue;
  }

  const metadata = parseFrontmatter(readFileSync(skillFile, 'utf8'));
  if (!metadata) {
    fail(`skills/${name}/SKILL.md 缺少合法 YAML frontmatter（--- ... ---）`);
    continue;
  }
  if (metadata.name !== name) {
    fail(`skills/${name}/SKILL.md 的 frontmatter name 应为 "${name}"，实际为 "${metadata.name ?? '(空)'}"`);
    continue;
  }
  if (!metadata.description || metadata.description.length < 12) {
    fail(`skills/${name}/SKILL.md 缺少清晰的触发条件 description`);
    continue;
  }
  if (!metadata.hasBody) {
    fail(`skills/${name}/SKILL.md 只有 frontmatter，没有流程正文`);
    continue;
  }
  ok(`skills/${name}/SKILL.md 格式有效`);

  for (const targetName of ['.agents', '.codebuddy']) {
    const targetDir = path.join(ROOT, targetName, 'skills', name);
    const problem = compareTrees(skillDir, targetDir);
    if (problem) {
      fail(`${targetName}/skills/${name}/ 与正文不一致（${problem}）；请运行 npm run skills:sync`);
    } else if (!existsSync(path.join(targetDir, MARKER))) {
      fail(`${targetName}/skills/${name}/ 缺少 ${MARKER} 管理标记；请运行 npm run skills:sync`);
    } else {
      ok(`${targetName}/skills/${name}/ 与正文一致`);
    }
  }
}

// ---------------------------------------------------------------------------
section('3. OpenSpec 官方工作流技能存在性');
// ---------------------------------------------------------------------------
for (const name of OFFICIAL_OPENSPEC_SKILLS) {
  for (const targetName of ['.agents', '.codebuddy']) {
    const skillFile = path.join(ROOT, targetName, 'skills', name, 'SKILL.md');
    if (existsSync(skillFile)) {
      ok(`${targetName}/skills/${name}/SKILL.md`);
    } else {
      fail(
        `缺少 OpenSpec 官方技能 ${targetName}/skills/${name}/SKILL.md；` +
          '请运行 npm run openspec:update 刷新（不要手动创建或修改官方技能）',
      );
    }
  }
}

// ---------------------------------------------------------------------------
section('4. OpenSpec 严格校验（使用项目本地 CLI）');
// ---------------------------------------------------------------------------
const openspecPackagePath = path.join(ROOT, 'node_modules', '@fission-ai', 'openspec', 'package.json');

if (!existsSync(openspecPackagePath)) {
  fail('未找到项目本地 OpenSpec（node_modules/@fission-ai/openspec）；请先运行 npm install');
} else {
  const openspecPackage = JSON.parse(readFileSync(openspecPackagePath, 'utf8'));
  const binField = openspecPackage.bin;
  const binRelative = typeof binField === 'string' ? binField : binField?.openspec;
  const cliPath = binRelative ? path.resolve(path.dirname(openspecPackagePath), binRelative) : null;

  if (!cliPath || !existsSync(cliPath)) {
    fail('无法解析项目本地 OpenSpec CLI 入口；请运行 npm install 重新安装依赖');
  } else {
    info(`OpenSpec CLI ${openspecPackage.version}：${rel(cliPath)}`);
    const runs = [
      {
        label: 'openspec validate --all --strict --no-interactive',
        args: ['--no-color', 'validate', '--all', '--strict', '--no-interactive'],
      },
      {
        label: 'openspec validate --archived --no-interactive',
        args: ['--no-color', 'validate', '--archived', '--no-interactive'],
      },
    ];

    for (const run of runs) {
      const result = spawnSync(process.execPath, [cliPath, ...run.args], {
        cwd: ROOT,
        encoding: 'utf8',
        env: { ...process.env, NO_COLOR: '1', FORCE_COLOR: '0' },
        maxBuffer: 16 * 1024 * 1024,
      });
      const output = [result.stdout, result.stderr]
        .filter(Boolean)
        .join('\n')
        .replace(/\r\n/g, '\n')
        .trim();
      const exitLabel = result.error ? `启动失败: ${result.error.message}` : `exit ${result.status}`;

      if (!result.error && result.status === 0) {
        ok(`${run.label}（${exitLabel}）`);
      } else {
        fail(`${run.label}（${exitLabel}）`);
      }
      if (output) {
        for (const line of output.split('\n')) console.log(`         ${line}`);
      }
    }
  }
}

// ---------------------------------------------------------------------------
section('5. 应用质量门（lint / typecheck / test / build）');
// ---------------------------------------------------------------------------
function runGateCommand(label, executable, args) {
  const result = spawnSync(executable, args, {
    cwd: ROOT,
    encoding: 'utf8',
    env: { ...process.env, NO_COLOR: '1', FORCE_COLOR: '0' },
    maxBuffer: 64 * 1024 * 1024,
  });
  const output = [result.stdout, result.stderr]
    .filter(Boolean)
    .join('\n')
    .replace(/\r\n/g, '\n')
    .trim();
  const exitLabel = result.error ? `启动失败: ${result.error.message}` : `exit ${result.status}`;
  if (!result.error && result.status === 0) {
    ok(`${label}（${exitLabel}）`);
  } else {
    fail(`${label}（${exitLabel}）`);
  }
  if (output) {
    const lines = output.split('\n');
    const shown = result.error || result.status !== 0 ? lines.slice(-40) : lines.slice(0, 5);
    for (const line of shown) console.log(`         ${line}`);
  }
  return !result.error && result.status === 0;
}

if (APPLICATION_GATES_READY) {
  info(`应用质量门已启用；应用目录当前包含 ${applicationFiles.length} 个非占位文件。`);
  const gates = [
    {
      label: 'npm run lint（eslint .）',
      entry: path.join(ROOT, 'node_modules', 'eslint', 'bin', 'eslint.js'),
      args: ['.'],
    },
    {
      label: 'npm run typecheck（tsc --noEmit -p tsconfig.json）',
      entry: path.join(ROOT, 'node_modules', 'typescript', 'bin', 'tsc'),
      args: ['--noEmit', '-p', 'tsconfig.json'],
    },
    {
      label: 'npm run build（tsc -p tsconfig.build.json）',
      entry: path.join(ROOT, 'node_modules', 'typescript', 'bin', 'tsc'),
      args: ['-p', 'tsconfig.build.json'],
    },
  ];

  let gatesPassed = true;
  for (const gate of [gates[0], gates[1]]) {
    if (!existsSync(gate.entry)) {
      fail(`${gate.label} 无法执行：缺少 ${rel(gate.entry)}；请先运行 npm install`);
      gatesPassed = false;
      continue;
    }
    if (!runGateCommand(gate.label, process.execPath, [gate.entry, ...gate.args])) {
      gatesPassed = false;
    }
  }

  const vitestEntry = path.join(ROOT, 'node_modules', 'vitest', 'vitest.mjs');
  const reportPath = path.join(ROOT, 'node_modules', '.cache', 'todo-vitest-report.json');
  if (!existsSync(vitestEntry)) {
    fail(`npm run test 无法执行：缺少 ${rel(vitestEntry)}；请先运行 npm install`);
    gatesPassed = false;
  } else {
    mkdirSync(path.dirname(reportPath), { recursive: true });
    rmSync(reportPath, { force: true });
    const testPassed = runGateCommand('npm run test（vitest run，JSON 报告）', process.execPath, [
      vitestEntry,
      'run',
      '--reporter=json',
      `--outputFile=${reportPath}`,
    ]);
    if (!testPassed) {
      gatesPassed = false;
    }
    if (!existsSync(reportPath)) {
      fail('Vitest JSON 报告未生成，无法确认测试计数');
      gatesPassed = false;
    } else {
      try {
        const report = JSON.parse(readFileSync(reportPath, 'utf8'));
        const total = Number(report.numTotalTests);
        const passed = Number(report.numPassedTests);
        const failed = Number(report.numFailedTests);
        const pending = Number(report.numPendingTests);
        const todo = Number(report.numTodoTests ?? 0);
        const summary = `total=${total} passed=${passed} failed=${failed} pending=${pending} todo=${todo}`;
        if (total > 0 && failed === 0 && pending === 0 && todo === 0 && passed === total) {
          ok(`Vitest 测试计数有效（${summary}）`);
        } else {
          fail(`Vitest 测试计数不满足要求（${summary}；要求 total>0、failed=0、pending=0、todo=0、passed=total）`);
          gatesPassed = false;
        }
      } catch (error) {
        fail(`Vitest JSON 报告解析失败：${error instanceof Error ? error.message : String(error)}`);
        gatesPassed = false;
      }
    }
  }

  const buildGate = gates[2];
  if (!existsSync(buildGate.entry)) {
    fail(`${buildGate.label} 无法执行：缺少 ${rel(buildGate.entry)}；请先运行 npm install`);
    gatesPassed = false;
  } else if (!runGateCommand(buildGate.label, process.execPath, [buildGate.entry, ...buildGate.args])) {
    gatesPassed = false;
  }

  if (gatesPassed) {
    info('应用质量门全部通过：lint、typecheck、测试（无失败/跳过/0 测试）与 build 均已真实执行。');
  }
} else if (applicationFiles.length === 0) {
  info(
    '应用目录骨架已就绪但尚无应用文件；当前通过仅代表仓库结构、技能同步与 OpenSpec 规格有效，不代表应用逻辑已验证。',
  );
} else {
  fail(
    `检测到 ${applicationFiles.length} 个应用目录文件，但应用质量门尚未接入：` +
      '请在本脚本第 5 节接入所选技术栈的 lint / test / build、确认测试数大于 0，再把 APPLICATION_GATES_READY 设为 true。',
  );
  info(`当前应用文件：${applicationFiles.slice(0, 5).join('、')}${applicationFiles.length > 5 ? ' 等' : ''}`);
}

// ---------------------------------------------------------------------------
console.log('');
if (failures === 0) {
  console.log('RESULT: PASS');
  process.exit(0);
}
console.log(`RESULT: FAIL（${failures} 项失败）`);
process.exit(1);
