$ErrorActionPreference = 'Stop'

$required = @(
    'MASTER_PROMPT.md',
    'AGENTS.md',
    'docs/STATUS.md',
    'docs/IMPLEMENTATION_PLAN.md',
    'docs/research/landscape.md',
    'docs/decisions/adr-001-initial-approach.md'
)

foreach ($path in $required) {
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        throw "Missing required Phase 0 file: $path"
    }
}

$landscapeLines = (Get-Content -LiteralPath 'docs/research/landscape.md').Count
if ($landscapeLines -le 50) {
    throw "Research landscape must contain more than 50 lines; found $landscapeLines"
}

Write-Output "Phase 0 evidence check passed: $($required.Count) required files exist; landscape has $landscapeLines lines."
