# verify.ps1 - fully self-managed verification for the Chemical mod.
#
# Runs, without any human supervision:
#   1. cleans up stale game/server processes (and anything holding port 25565)
#   2. audits the data files (missing substance references, broken JSON) and
#      checks translation key completeness / placeholders (LANG gate)
#   3. headless server self-test (container + chemistry suites), auto-halts
#   4. optional client boot smoke test with a watchdog that kills the game
#   5. prints a compact PASS/FAIL summary and the log paths
#
# Usage:  pwsh -File tools/verify.ps1 [-SkipClient] [-ClientSeconds 90]

param(
    [switch]$SkipClient,
    [int]$ClientSeconds = 90
)

$ErrorActionPreference = "Continue"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$logDir = Join-Path $root "tools\\logs"
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$summary = @()

function Log($msg) { Write-Host $msg }

function Stop-GameProcesses {
    $pids = Get-Process -Name java, javaw -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id
    if ($pids) {
        Log "  killing stale java processes: $($pids -join ',')"
        $pids | ForEach-Object { Stop-Process -Id $_ -Force -ErrorAction SilentlyContinue }
        Start-Sleep -Seconds 2
    }
    try {
        $conns = Get-NetTCPConnection -LocalPort 25565 -State Listen -ErrorAction SilentlyContinue
        foreach ($c in $conns) { Stop-Process -Id $c.OwningProcess -Force -ErrorAction SilentlyContinue }
    } catch { }
}

# ---------------------------------------------------------------- 1. cleanup
Log "[1/5] cleaning up stale processes"
Stop-GameProcesses

# ------------------------------------------------------------- 2. data audit
Log "[2/5] auditing data files"
$audit = Join-Path $logDir "audit.log"
$py = if ($env:CHEMICAL_PYTHON) { $env:CHEMICAL_PYTHON } else { "python" }
$auditScript = Join-Path $PSScriptRoot "audit_data.py"
& $py $auditScript *> $audit
$auditTail = Get-Content $audit -Tail 3 | Out-String
Log $auditTail.Trim()
if ($LASTEXITCODE -ne 0) { $summary += "AUDIT: FAIL"; } else { $summary += "AUDIT: OK" }

# V18 product-use gate: every product needs >=2 real recipe consumers or one
# implemented world effect. It now also covers the adhesive demand added to the
# distillation-column recipe.
$productUse = Join-Path $logDir "product-use-audit.log"
& $py (Join-Path $PSScriptRoot "audit_product_uses.py") *> $productUse
$productUseExit = $LASTEXITCODE
$productUseTail = Get-Content $productUse -Tail 2 | Out-String
Log $productUseTail.Trim()
if ($productUseExit -ne 0) { $summary += "PRODUCT-USE: FAIL"; } else { $summary += "PRODUCT-USE: OK" }

# V18 product-economy gate: every product has use, demand and recycling
# relations, exactly two of six demand classes, and five categories each have
# at least two products. Bad relation data is a hard failure (no silent skip).
$productEconomy = Join-Path $logDir "product-economy-audit.log"
& $py (Join-Path $PSScriptRoot "audit_product_economy.py") *> $productEconomy
$productEconomyExit = $LASTEXITCODE
$productEconomyTail = Get-Content $productEconomy -Tail 3 | Out-String
Log $productEconomyTail.Trim()
if ($productEconomyExit -ne 0) { $summary += "PRODUCT-ECONOMY: FAIL"; } else { $summary += "PRODUCT-ECONOMY: OK" }

# V18 audit regressions: malformed relations must keep failing loudly even if
# the shipped data currently passes. This runs the script's Python unit tests.
$productEconomyTests = Join-Path $logDir "product-economy-tests.log"
& $py (Join-Path $PSScriptRoot "test_audit_product_economy.py") *> $productEconomyTests
$productEconomyTestsExit = $LASTEXITCODE
$productEconomyTestsTail = Get-Content $productEconomyTests -Tail 2 | Out-String
Log $productEconomyTestsTail.Trim()
if ($productEconomyTestsExit -ne 0) { $summary += "PRODUCT-ECONOMY-TESTS: FAIL"; } else { $summary += "PRODUCT-ECONOMY-TESTS: OK" }

# V19 acquisition-path gate: 40 real paths across >=6 production-chain
# directions, each checked against the six release criteria. The full item
# universe is classified separately; its open survival gaps are recorded in
# the summary instead of being hidden (the audit script's --strict-gaps flag
# turns them into a hard failure once the gaps are closed).
$v19Paths = Join-Path $logDir "v19-paths-audit.log"
& $py (Join-Path $PSScriptRoot "audit_v19_paths.py") *> $v19Paths
$v19PathsExit = $LASTEXITCODE
$v19PathsTail = Get-Content $v19Paths -Tail 2 | Out-String
Log $v19PathsTail.Trim()
if ($v19PathsExit -ne 0) {
    $summary += "V19-PATHS: FAIL"
} else {
    $v19GapLine = Get-Content $v19Paths | Where-Object { $_ -match 'full-item gate:' } | Select-Object -First 1
    if ($v19GapLine) { $summary += ("V19-PATHS: OK (" + $v19GapLine.Trim() + ")") } else { $summary += "V19-PATHS: OK" }
}
$v19PathsTests = Join-Path $logDir "v19-paths-tests.log"
& $py (Join-Path $PSScriptRoot "test_audit_v19_paths.py") *> $v19PathsTests
$v19PathsTestsExit = $LASTEXITCODE
$v19PathsTestsTail = Get-Content $v19PathsTests -Tail 2 | Out-String
Log $v19PathsTestsTail.Trim()
if ($v19PathsTestsExit -ne 0) { $summary += "V19-PATHS-TESTS: FAIL"; } else { $summary += "V19-PATHS-TESTS: OK" }

# V9-a.1 multiblock gate: every data/<ns>/multiblocks/*.json follows schema 1
# (id/path, bounds/layers, one controller cell, legend, ports, scaling), every
# chemical material is a registered block, and the controller block has its
# blockstate/model/recipe/language keys. Bad files fail hard; an unknown
# non-chemical material is only a warning.
$multiblockLog = Join-Path $logDir "multiblock-audit.log"
& $py (Join-Path $PSScriptRoot "audit_multiblocks.py") *> $multiblockLog
$multiblockExit = $LASTEXITCODE
$multiblockTail = Get-Content $multiblockLog -Tail 2 -ErrorAction SilentlyContinue | Out-String
Log $multiblockTail.Trim()
if ($multiblockExit -ne 0) { $summary += "MULTIBLOCK: FAIL" } else { $summary += "MULTIBLOCK: OK" }

# V9-a.1 audit regressions: malformed patterns, unregistered chemical blocks
# and missing controller assets must keep failing loudly.
$multiblockTests = Join-Path $logDir "multiblock-audit-tests.log"
& $py (Join-Path $PSScriptRoot "test_audit_multiblocks.py") *> $multiblockTests
$multiblockTestsExit = $LASTEXITCODE
$multiblockTestsTail = Get-Content $multiblockTests -Tail 2 -ErrorAction SilentlyContinue | Out-String
Log $multiblockTestsTail.Trim()
if ($multiblockTestsExit -ne 0) { $summary += "MULTIBLOCK-TESTS: FAIL"; } else { $summary += "MULTIBLOCK-TESTS: OK" }

# V13 language gate: en_us/zh_cn are the shipped languages and must stay 100%
# complete with zero placeholder errors; any other language present in the
# lang directory is checked at --min 0.95. Missing keys fall back to en_us at
# runtime, so the gate reports them instead of silently leaving English UI.
$langLog = Join-Path $logDir "lang.log"
& $py (Join-Path $PSScriptRoot "check_lang.py") --min 0.95 --strict-placeholders --require-complete "en_us,zh_cn" *> $langLog
$langExit = $LASTEXITCODE
$langTail = Get-Content $langLog -Tail 1 -ErrorAction SilentlyContinue | Out-String
Log $langTail.Trim()
if ($langExit -ne 0) { $summary += "LANG: FAIL" } else { $summary += "LANG: OK" }

# jar asset audit: models / blockstates / textures / lang / recipes / advancements
$jarAudit = Join-Path $logDir "jar-audit.log"
$releaseJar = Get-ChildItem (Join-Path $root "release") -Filter "chemical-*.jar" -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
$builtJar = Get-ChildItem (Join-Path $root "build\\libs") -Filter "chemical-*.jar" -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
$jarToAudit = if ($releaseJar) { $releaseJar.FullName } elseif ($builtJar) { $builtJar.FullName } else { $null }
if ($jarToAudit) {
    & $py (Join-Path $PSScriptRoot "jar_audit.py") $jarToAudit *> $jarAudit
} else {
    "jar=missing (no release or build/libs jar)" | Set-Content $jarAudit -Encoding UTF8
}
$jarTail = Get-Content $jarAudit -Tail 2 | Out-String
Log $jarTail.Trim()
if ($LASTEXITCODE -ne 0) { $summary += "JAR: FAIL"; } else { $summary += "JAR: OK" }

# Gibbs formation table audit (P6b.1/P6b.5b): coverage, confidence and source
# discipline checked from the data files before the game or a test JVM starts.
# A problems count above zero is a hard gate.
$gibbsAudit = Join-Path $logDir "gibbs-audit.log"
& $py (Join-Path $PSScriptRoot "audit_gibbs.py") --root "src/main/resources/data/chemical" *> $gibbsAudit
$gibbsTail = Get-Content $gibbsAudit -Tail 2 | Out-String
Log $gibbsTail.Trim()
if ($LASTEXITCODE -ne 0) { $summary += "GIBBS: FAIL"; } else { $summary += "GIBBS: OK" }

# V12 art style lint (ART-STYLE-GUIDE section 8.2 T10): batch palette, outline,
# glass alpha, GUI atlas and 1:1 model face UV. Legacy full-face UVs are only
# reported (the guide defers them to 19.3), batch violations are a hard gate.
$artLint = Join-Path $logDir "art-lint.log"
& $py (Join-Path $PSScriptRoot "art_lint.py") *> $artLint
$artTail = Get-Content $artLint -Tail 1 | Out-String
Log $artTail.Trim()
if ($LASTEXITCODE -ne 0) { $summary += "ART-LINT: FAIL"; } else { $summary += "ART-LINT: OK" }

# ------------------------------------------------------------------ 3. build
Log "[3/5] building"
$buildLog = Join-Path $logDir "build.log"
& .\\gradlew.bat build --console=plain *> $buildLog
if ($LASTEXITCODE -eq 0) { $summary += "BUILD: OK" } else { $summary += "BUILD: FAIL"; }
if ($LASTEXITCODE -eq 0) {
    $fresh = Get-ChildItem (Join-Path $root "build\\libs") -Filter "chemical-*.jar" -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if ($fresh) {
        New-Item -ItemType Directory -Force -Path (Join-Path $root "release") | Out-Null
        Copy-Item $fresh.FullName (Join-Path $root ("release\\" + $fresh.Name)) -Force
        Log ("  refreshed release/" + $fresh.Name)
    }
}

# P7-DEBUG release hygiene gate: the production jar must not contain a single
# com/chemical/debug entry (the 30 self-test classes now live in src/selftest).
$prodJar = Get-ChildItem (Join-Path $root "build\\libs") -Filter "chemical-*.jar" -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notmatch '-sources' } | Sort-Object LastWriteTime -Descending | Select-Object -First 1
if ($prodJar) {
    $debugCount = & $py -c "import sys,zipfile;print(sum(1 for n in zipfile.ZipFile(sys.argv[1]).namelist() if n.startswith('com/chemical/debug/')))" $prodJar.FullName
    $debugExit = $LASTEXITCODE
    $debugCount = "$debugCount".Trim()
    Log "  $($prodJar.Name): com/chemical/debug entries = $debugCount (expected 0)"
    if ($debugExit -eq 0 -and $debugCount -eq '0') {
        $summary += "JAR-SELFTEST: OK (0 self-test entries in production jar)"
    } else {
        $summary += "JAR-SELFTEST: FAIL ($debugCount com/chemical/debug entry/entries in $($prodJar.Name), exit=$debugExit)"
    }
} else {
    $summary += "JAR-SELFTEST: FAIL (no production jar in build/libs)"
}

# ------------------------------------------------------- 4. headless selftest
Log "[4/5] headless server self-test"
# A clean checkout/CI has no run/ directory and Minecraft refuses to boot
# without an accepted EULA, which would make the self-test report zero checks.
$runDir = Join-Path $root "run"
if (-not (Test-Path $runDir)) { New-Item -ItemType Directory -Path $runDir -Force | Out-Null }
$eulaFile = Join-Path $runDir "eula.txt"
if (-not (Test-Path $eulaFile)) { Set-Content -Path $eulaFile -Value "eula=true" -Encoding ASCII }

# The worldgen self-test uses fixed chunk coordinates, so the clean CI run must
# not inherit a random seed. Always recreate a dedicated deterministic world.
$selftestWorld = Join-Path $runDir "chemical_selftest_p0"
if (Test-Path $selftestWorld) { Remove-Item -Recurse -Force $selftestWorld }
$serverProps = Join-Path $runDir "server.properties"
$props = [ordered]@{}
if (Test-Path $serverProps) {
    Get-Content $serverProps | ForEach-Object {
        if ($_ -match '^([^=]+)=(.*)$') { $props[$matches[1]] = $matches[2] }
    }
}
$props["level-name"] = "chemical_selftest_p0"
$props["level-seed"] = "42"
$props["online-mode"] = "false"
$props["spawn-protection"] = "0"
$props.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" } | Set-Content -Path $serverProps -Encoding ASCII
# Opt in through the JVM system property (read by ChemicalMod.onServerStarted); a stray
# CHEMICAL_SELFTEST environment variable must never trigger the self-test on a player's server.
$selfTestOption = "-Dchemical.selfTestEnabled=true"
$javaToolOptionsPrev = $env:JAVA_TOOL_OPTIONS
if ([string]::IsNullOrEmpty($javaToolOptionsPrev)) {
    $env:JAVA_TOOL_OPTIONS = $selfTestOption
} else {
    $env:JAVA_TOOL_OPTIONS = "$javaToolOptionsPrev $selfTestOption"
}
$selfLog = Join-Path $logDir "selftest.log"
# P7-DEBUG: the self-test classes live in the src/selftest source set, which is only
# attached to development runs with -Pselftest; the production jar never contains them.
$proc = Start-Process -FilePath ".\\gradlew.bat" -ArgumentList "runServer -Pselftest --console=plain" `
    -RedirectStandardOutput $selfLog -RedirectStandardError "$selfLog.err" -PassThru -WindowStyle Hidden
$deadline = (Get-Date).AddMinutes(6)
while (-not $proc.HasExited -and (Get-Date) -lt $deadline) { Start-Sleep -Seconds 5 }
if (-not $proc.HasExited) {
    Log "  self-test timed out, killing"
    Stop-Process -Id $proc.Id -Force -ErrorAction SilentlyContinue
    Stop-GameProcesses
}
if ($null -eq $javaToolOptionsPrev) {
    Remove-Item Env:\JAVA_TOOL_OPTIONS -ErrorAction SilentlyContinue
} else {
    $env:JAVA_TOOL_OPTIONS = $javaToolOptionsPrev
}
$pass = (Select-String -Path $selfLog -Pattern '\[PASS\]' -ErrorAction SilentlyContinue | Measure-Object).Count
$fail = (Select-String -Path $selfLog -Pattern '\[FAIL\]' -ErrorAction SilentlyContinue | Measure-Object).Count
$done = (Select-String -Path $selfLog -Pattern 'chemistry self-test done' -ErrorAction SilentlyContinue | Measure-Object).Count
$wfPass = (Select-String -Path $selfLog -Pattern 'WF-PASS' -ErrorAction SilentlyContinue | Measure-Object).Count
$wfFail = (Select-String -Path $selfLog -Pattern 'WF-FAIL' -ErrorAction SilentlyContinue | Measure-Object).Count
# P7-DEBUG: SelfTestHooks logs this marker once the reflective entry point resolved;
# without it the selftest source set is not on the runServer classpath (-Pselftest).
$hook = (Select-String -Path $selfLog -Pattern '\[SELFTEST-HOOK\] loaded' -ErrorAction SilentlyContinue | Measure-Object).Count
Log "  PASS=$pass FAIL=$fail walkthroughs=$wfPass/$wfFail suites_completed=$done hook=$hook"
if ($fail -eq 0 -and $wfFail -eq 0 -and $done -ge 1 -and $pass -gt 20 -and $hook -ge 1) { $summary += "SELFTEST: OK ($pass checks + $wfPass walkthroughs)" }
else {
    $summary += "SELFTEST: FAIL (PASS=$pass FAIL=$fail WF=$wfPass/$wfFail suites=$done hook=$hook)"
    if ($hook -lt 1) { $summary += "SELFTEST-HOOK: FAIL (no [SELFTEST-HOOK] loaded; selftest source set not on the runServer classpath, check -Pselftest)" }
    Select-String -Path $selfLog -Pattern '\[FAIL\]' -ErrorAction SilentlyContinue |
        Select-Object -First 8 | ForEach-Object { Log ("  " + $_.Line.Substring(0, [Math]::Min(200, $_.Line.Length))) }
}

# --------------------------------------------------------- 5. client watchdog
if (-not $SkipClient) {
    Log "[5/5] client boot smoke test (watchdog ${ClientSeconds}s)"
    $clientLog = Join-Path $logDir "client.log"
    $env:CHEMICAL_SELFTEST = "1"
    $cproc = Start-Process -FilePath ".\\gradlew.bat" -ArgumentList "runClient --console=plain" `
        -RedirectStandardOutput $clientLog -RedirectStandardError "$clientLog.err" -PassThru -WindowStyle Hidden
    $ok = $false
    $end = (Get-Date).AddSeconds($ClientSeconds)
    while (-not $cproc.HasExited -and (Get-Date) -lt $end) {
        Start-Sleep -Seconds 3
        if (Select-String -Path $clientLog -Pattern "Sound engine started" -Quiet -ErrorAction SilentlyContinue) {
            $ok = $true
            Start-Sleep -Seconds 5
            break
        }
    }
    Stop-GameProcesses
    if (-not $cproc.HasExited) { Stop-Process -Id $cproc.Id -Force -ErrorAction SilentlyContinue }
    $env:CHEMICAL_SELFTEST = $null
    $clientPass = (Select-String -Path $clientLog -Pattern '\[CLIENT-PASS\]' -ErrorAction SilentlyContinue | Measure-Object).Count
    $clientFail = (Select-String -Path $clientLog -Pattern '\[CLIENT-FAIL\]' -ErrorAction SilentlyContinue | Measure-Object).Count
    if ($ok -and $clientFail -eq 0) { $summary += "CLIENT: OK (main menu, $clientPass render checks, watchdog kill)" }
    elseif ($ok) { $summary += "CLIENT: FAIL (main menu reached but $clientFail render check(s) failed)" }
    else { $summary += "CLIENT: FAIL (no main menu within ${ClientSeconds}s)" }
    if ($ok) {
        $err = Select-String -Path $clientLog -Pattern "Missing model|Unable to load model|Parsing error loading recipe" -ErrorAction SilentlyContinue |
            Select-Object -First 5 | ForEach-Object { $_.Line }
        if ($err) { $summary += "CLIENT WARNINGS:"; $summary += ($err -join "`n") }
    }
}

Log ""
Log "================ VERIFY SUMMARY ================"
$summary | ForEach-Object { Log $_ }
Log "logs: $logDir"
Log "==============================================="

if (($summary | Where-Object { $_ -match 'FAIL' }).Count -gt 0) {
    exit 1
}
exit 0
