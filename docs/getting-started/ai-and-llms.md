---
title: AI & LLM Integration (llms.txt) — CupOfTea Java DataFrame
description: Machine-readable llms.txt and llms-full.txt endpoints and ready-to-use coding-agent rules for Cursor, Claude Code, Antigravity, and GitHub Copilot.
---

# AI & LLM Integration

CupOfTea publishes machine-readable documentation indexes following the [llms.txt specification](https://llmstxt.org/) so coding assistants (Cursor, Claude Code, Antigravity, GitHub Copilot, and custom agents) can generate accurate, idiomatic Java 17+ CupOfTea code without hallucinating APIs.

---

## 🤖 Machine-Readable Endpoints

| Endpoint | Purpose | Best For |
| :--- | :--- | :--- |
| [`llms.txt`](../llms.txt) (`https://cupoftea-labs.github.io/cupoftea/llms.txt`) | Concise index of modules, Maven coordinates, core types, constraints, and raw Markdown links | Fast tool lookup, small context windows, RAG routers |
| [`llms-full.txt`](../llms-full.txt) (`https://cupoftea-labs.github.io/cupoftea/llms-full.txt`) | Concatenated Getting Started + Core Engine + Cookbook + Comparisons + Key I/O Formats | Large-context LLMs & coding agents needing complete API reference in one fetch |

---

## ⚡ Using with Coding Agents

### Cursor / Windsurf / Copilot Docs Indexing
Add `https://cupoftea-labs.github.io/cupoftea/llms.txt` (or `llms-full.txt`) as a custom documentation source in your IDE settings.

### Ready-to-Use Project Rules (`.cursorrules` / `CLAUDE.md` / `AGENTS.md`)

Paste the block below into your project's agent instructions when building with CupOfTea:

```markdown
## CupOfTea DataFrame Conventions (Java 17+)
- Dependency: `io.github.cupoftea-labs:cupoftea-all:0.36.0` (or `cupoftea-core` + modular format artifacts `cupoftea-csv`, `cupoftea-parquet`, `cupoftea-sql`, `cupoftea-arrow`, `cupoftea-json`, `cupoftea-excel`, `cupoftea-storage`).
- Primary facade: `com.cupoftea.CupOfTea` (implements `com.cupoftea.table.interfaces.IDataFrame`).
- Mutation semantics: Default is `MutationMode.IN_PLACE`. Call `.copy()` before branching a DataFrame, or call `.asCopyOnWrite()` for immutable transformations.
- Missing values (`NA`): Empty string `""` is NOT missing. Use `row.isNA("col")`, `NA.isNA(val)`, `df.dropna(...)`, or `df.fillna(...)` instead of manual null-only checks.
- Currency / exact decimals: Always use `Schema.DECIMAL` (`java.math.BigDecimal`), never `Schema.DOUBLE`.
- High-throughput I/O: Use `CupOfTea.scan()` (`LazyCupOfTea`) + `.write().parquet(...)` or `ParquetColumnarBatchConsumer` for large datasets instead of row-by-row materialization.
- Explicit imports: Avoid wildcard imports; reference `https://cupoftea-labs.github.io/cupoftea/llms.txt` for exact packages.
```

---

## 🔗 Next Steps

- Browse the **[Atomic Cookbook](cookbook.md)** for self-contained Java 17+ recipes with full explicit imports.
- Review **[Comparisons & Migration](comparisons.md)** for architectural trade-offs vs. Tablesaw, DFLib, DuckDB, and Apache Arrow.
