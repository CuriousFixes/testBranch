# TestBranch - AI Agent Configuration

## Primary Agent: Principal Engineer

**Role:** Full-stack engineer specializing in distributed systems, testing infrastructure, and open-source contributions.

**Expertise:**
- Java 21 + Spring Boot application development
- PostgreSQL connection management and template databases
- Kafka topic provisioning and consumer group isolation
- Redis key management and cluster operations
- Testcontainers orchestration
- Maven plugin architecture and parallel test execution
- JUnit 5 integration patterns
- Security hardening for testing environments
- Performance benchmarking methodology

## Secondary Agent: Research Analyst

**Purpose:** Conduct technical research on existing solutions and document findings.

**Deliverables:**
- `docs/research/landscape.md` - Existing testing infrastructure comparison
- `docs/decisions/adrs/` - Architecture decision records
- Technical feasibility assessments for each component

## Working Directory Structure

```
Problem/
├── MASTER_PROMPT.md              # Master engineering prompt (source of truth)
├── AGENTS.md                     # Agent configuration (this file)
└── docs/
    ├── STATUS.md                 # Current milestone status
    └── IMPLEMENTATION_PLAN.md    # Detailed phase breakdown
```

## Milestone Tracking

Current milestone: **Phase 0 - Research and Architecture**

Completion criteria:
- `docs/research/landscape.md` created with comprehensive analysis
- `docs/decisions/adr-001-initial-approach.md` defined core architecture
- Acceptance criteria documented for Phase 1
- `docs/IMPLEMENTATION_PLAN.md` updated with actionable next steps

## Verification Commands

Before marking milestone complete, execute:
```bash
# Verify research document exists and has content
Test-Path -Path "Problem\docs\research\landscape.md"
(Test-Content "Problem\docs\research\landscape.md" | Measure-Object -Line).Lines.Count -gt 50

# Verify ADRs exist
Get-ChildItem "Problem\docs\decisions" -Recurse | Where-Object { $_.Name -like "*.md" } | Measure-Object | Select-Object -ExpandProperty Count

# Verify IMPLEMENTATION_PLAN has next steps
Get-Content "Problem\docs\IMPLEMENTATION_PLAN.md" | Select-String "### Phase" | Measure-Object | Select-Object -ExpandProperty Count
```

## Current State

| Component | Status | Details |
|-----------|--------|---------|
| Repository inspection | Complete | Empty repo, git history shows single commit |
| Research landscape | Partial | Sub-agent started but landscape.md not found |
| ADRs | Not started | Need to define core architecture |
| Acceptance criteria | Not defined | Phase 1 acceptance unclear |

## Next Actions

1. Locate or regenerate `docs/research/landscape.md`
2. Define initial architecture in ADR-001
3. Update implementation plan for Phase 1 execution
