#!/usr/bin/env node
// 把 skills/ 下的项目方法技能同步为代理可发现的副本。
// 仅管理含 .project-skill.json 标记的副本；绝不覆盖 OpenSpec 官方技能或未标记目录。

import {
  cpSync,
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  rmSync,
  writeFileSync,
} from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CANONICAL_DIR = path.join(ROOT, 'skills');
const TARGETS = ['.agents', '.codebuddy'];
const MARKER = '.project-skill.json';

const rel = (absolutePath) => path.relative(ROOT, absolutePath).split(path.sep).join('/');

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

function sameTree(sourceDir, targetDir) {
  if (!existsSync(targetDir)) return false;
  const sourceFiles = listFiles(sourceDir);
  const targetFiles = listFiles(targetDir);
  if (sourceFiles.length !== targetFiles.length) return false;
  return sourceFiles.every(
    (file, index) =>
      file === targetFiles[index] &&
      readFileSync(path.join(sourceDir, file)).equals(readFileSync(path.join(targetDir, file))),
  );
}

if (!existsSync(CANONICAL_DIR)) {
  console.error('缺少 skills/ 目录，无法同步。');
  process.exit(1);
}

const skillNames = readdirSync(CANONICAL_DIR, { withFileTypes: true })
  .filter((entry) => entry.isDirectory() && existsSync(path.join(CANONICAL_DIR, entry.name, 'SKILL.md')))
  .map((entry) => entry.name)
  .sort();
const canonicalSet = new Set(skillNames);

if (skillNames.length === 0) {
  console.error('skills/ 下没有可同步的项目技能。');
  process.exit(1);
}

let synced = 0;
let unchanged = 0;
let pruned = 0;

for (const targetName of TARGETS) {
  const targetRoot = path.join(ROOT, targetName, 'skills');
  mkdirSync(targetRoot, { recursive: true });
  console.log(`\n同步到 ${rel(targetRoot)}/`);

  for (const entry of readdirSync(targetRoot, { withFileTypes: true })) {
    if (!entry.isDirectory()) continue;
    const candidate = path.join(targetRoot, entry.name);
    if (!canonicalSet.has(entry.name) && existsSync(path.join(candidate, MARKER))) {
      rmSync(candidate, { recursive: true, force: true });
      pruned += 1;
      console.log(`  [prune] ${entry.name}（正文源已删除）`);
    }
  }

  for (const name of skillNames) {
    const sourceDir = path.join(CANONICAL_DIR, name);
    const targetDir = path.join(targetRoot, name);
    const targetExists = existsSync(targetDir);
    const markerPath = path.join(targetDir, MARKER);

    if (targetExists && !existsSync(markerPath)) {
      throw new Error(
        `拒绝覆盖未由本脚本管理的目录：${rel(targetDir)}。` +
          ' 请先手动确认它是 OpenSpec 官方技能还是用户自定义技能，再重新同步。',
      );
    }

    const markerContent = `${JSON.stringify(
      {
        generated: true,
        source: `skills/${name}`,
        generator: 'scripts/sync-skills.mjs',
      },
      null,
      2,
    )}\n`;

    if (!sameTree(sourceDir, targetDir)) {
      rmSync(targetDir, { recursive: true, force: true });
      cpSync(sourceDir, targetDir, { recursive: true });
      writeFileSync(markerPath, markerContent, 'utf8');
      synced += 1;
      console.log(`  [sync]  ${name}`);
    } else {
      if (!existsSync(markerPath) || readFileSync(markerPath, 'utf8') !== markerContent) {
        writeFileSync(markerPath, markerContent, 'utf8');
      }
      unchanged += 1;
      console.log(`  [ok]    ${name}`);
    }
  }
}

console.log(`\n完成：${synced} 个更新，${unchanged} 个已一致，${pruned} 个清理。`);
console.log('下一步：运行 npm run check 验证技能一致性与 OpenSpec 规格。');
