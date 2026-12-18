# check_lang.ps1 - convenience wrapper around tools/check_lang.py.
#
# The default run matches the LANG gate inside verify.ps1: en_us/zh_cn must be
# 100% complete and any other language in the lang directory must reach 95%,
# with zero placeholder errors.
#
# Usage:
#   pwsh -File tools/check_lang.ps1
#   pwsh -File tools/check_lang.ps1 -Min 0.95 -StrictPlaceholders
#   pwsh -File tools/check_lang.ps1 -Json
#   pwsh -File tools/check_lang.ps1 -LangDir path\to\lang -RequireComplete ""

param(
    [double]$Min = 0.95,
    [switch]$StrictPlaceholders,
    [switch]$Json,
    [string]$LangDir = "",
    [string]$RequireComplete = "en_us,zh_cn"
)

$ErrorActionPreference = "Stop"
$py = "C:\Users\13309\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\python\python.exe"
if (-not (Test-Path $py)) { $py = "python" }

$cliArgs = @(
    (Join-Path $PSScriptRoot "check_lang.py"),
    "--min",
    $Min.ToString([System.Globalization.CultureInfo]::InvariantCulture)
)
if ($StrictPlaceholders) { $cliArgs += "--strict-placeholders" }
if ($Json) { $cliArgs += "--json" }
if ($RequireComplete) { $cliArgs += @("--require-complete", $RequireComplete) }
if ($LangDir) { $cliArgs += @("--lang-dir", $LangDir) }

& $py @cliArgs
exit $LASTEXITCODE
