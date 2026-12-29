#!/usr/bin/env node
/**
 * Validates every ```mermaid fenced code block under docs/ using Mermaid's real parser.
 * Fails with exit code 1 if any diagram has a syntax error.
 *
 * Dependencies (installed in CI / temporary dir): mermaid, jsdom, dompurify
 */

import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { fileURLToPath, pathToFileURL } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "../..");
const docsDir = path.join(repoRoot, "docs");
const modulesBase = path.resolve(
  process.env.MERMAID_NODE_MODULES || path.join(__dirname, "mermaid", "node_modules")
);
const requireFromBase = createRequire(path.join(modulesBase, "_resolver.cjs"));
const { JSDOM } = requireFromBase("jsdom");

// Bootstrap a minimal DOM environment required by Mermaid v11's parser
const dom = new JSDOM("<!DOCTYPE html><html><body></body></html>", {
  url: "https://cupoftea-labs.github.io/cupoftea/",
});
globalThis.window = dom.window;
globalThis.document = dom.window.document;
globalThis.DOMParser = dom.window.DOMParser;
globalThis.Node = dom.window.Node;
globalThis.Element = dom.window.Element;
globalThis.HTMLElement = dom.window.HTMLElement;
globalThis.SVGElement = dom.window.SVGElement;
if (!globalThis.navigator) {
  Object.defineProperty(globalThis, "navigator", {
    value: dom.window.navigator,
    configurable: true,
  });
}

const mermaidEntry = pathToFileURL(path.join(modulesBase, "mermaid/dist/mermaid.esm.mjs")).href;
const { default: mermaid } = await import(mermaidEntry);
mermaid.initialize({ startOnLoad: false, securityLevel: "strict" });

function walkMarkdownFiles(dir, results = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      walkMarkdownFiles(full, results);
    } else if (entry.isFile() && entry.name.endsWith(".md")) {
      results.push(full);
    }
  }
  return results;
}

function extractMermaidBlocks(content) {
  const lines = content.split(/\r?\n/);
  const blocks = [];
  let inBlock = false;
  let startLine = 0;
  let buffer = [];

  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (!inBlock && /^\s*```mermaid\s*$/.test(line)) {
      inBlock = true;
      startLine = i + 1;
      buffer = [];
    } else if (inBlock && /^\s*```\s*$/.test(line)) {
      blocks.push({ startLine, code: buffer.join("\n").trim() });
      inBlock = false;
    } else if (inBlock) {
      buffer.push(line);
    }
  }

  if (inBlock) {
    blocks.push({ startLine, code: buffer.join("\n").trim(), unclosed: true });
  }
  return blocks;
}

const files = walkMarkdownFiles(docsDir).sort();
let totalBlocks = 0;
let failures = 0;

for (const file of files) {
  const rel = path.relative(repoRoot, file);
  const content = fs.readFileSync(file, "utf8");
  const blocks = extractMermaidBlocks(content);

  for (const block of blocks) {
    totalBlocks++;
    if (block.unclosed) {
      console.error(`FAIL ${rel}:${block.startLine}: Unclosed mermaid fenced block`);
      failures++;
      continue;
    }
    try {
      await mermaid.parse(block.code);
      console.log(`OK   ${rel}:${block.startLine}`);
    } catch (err) {
      console.error(`FAIL ${rel}:${block.startLine}: ${err?.message || err}`);
      failures++;
    }
  }
}

if (totalBlocks === 0) {
  console.error("ERROR: No Mermaid diagrams found under docs/.");
  process.exit(1);
}

if (failures > 0) {
  console.error(`\nMermaid validation failed: ${failures} of ${totalBlocks} diagram(s) invalid.`);
  process.exit(1);
}

console.log(`\nMermaid validation passed: ${totalBlocks} diagram(s) verified.`);
