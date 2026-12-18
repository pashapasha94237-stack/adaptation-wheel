param([Parameter(Mandatory)][string]$Jar)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$boostName = 'adapt-boost-1.20.1-forge-1.8.7.jar'
$expectedBoost = '116e807109b892370b90be02806875ab4c34967f9786eb427425723d882fa8ec'
$expectedSource = '360b800c8f63a6b3071131df031027d2838edc159e93afd51dcede60987e87f8'
$source = Join-Path $PSScriptRoot ('embedded-src/' + $boostName.Replace('.jar','-sources.zip'))
if ((Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash -ne $expectedSource) { throw 'Wrong corresponding source for Adapt Boost' }

function Test-ReleaseEntries($zip,[bool]$isBoost) {
    $names = [Collections.Generic.HashSet[string]]::new([StringComparer]::OrdinalIgnoreCase)
    $nested = 0
    foreach ($entry in $zip.Entries) {
        $path = $entry.FullName
        if (!$names.Add($path) -or $path -match '(^/|^\w:|\\|(^|/)\.\.(/|$))') { throw "Ambiguous entry $path" }
        if ($path -match '(?i)\.(jar|zip|7z|rar|exe|bat|cmd|ps1|py|vbs|dll|so|dylib|sh|gguf|key|pem|log)$') {
            if ($isBoost -or $path -cne "META-INF/jarjar/$boostName") { throw "Unexpected binary or archive $path" }
            $nested++
        }
        if ($path -match '(?i)(/gametest/|/test/|SmokeProbe|SmokeChecks|LocalModelDownload|gradle-wrapper|(?:Test|Tests|TestWorker|Probe)(?:\$[^/]*)?\.class$)') {throw "Developer-only entry $path"}
        $stream = $entry.Open()
        $buffer = [IO.MemoryStream]::new()
        try {
            $stream.CopyTo($buffer)
            if ($buffer.Length -ne $entry.Length) { throw "Incomplete entry $path" }
            $bytes = $buffer.ToArray()
            if ($path -match '\.jar$') {
                $sha = [Security.Cryptography.SHA256]::Create()
                try { $actual = [BitConverter]::ToString($sha.ComputeHash($bytes)).Replace('-','') } finally { $sha.Dispose() }
                if ($actual -ne $expectedBoost) { throw 'Wrong Boost SHA-256' }
                $buffer.Position=0
                $child = [IO.Compression.ZipArchive]::new($buffer,[IO.Compression.ZipArchiveMode]::Read)
                try { Test-ReleaseEntries $child $true } finally { $child.Dispose() }
            } elseif ($path -match '\.class$') {
                $text = [Text.Encoding]::UTF8.GetString($bytes)
                if ($text -match 'LocalModelDownload|downloadCancellation|installRuntime|SmokeProbe|fakeBattery|adaptationwheel.fps.smoke|callerForTests|ADAPTATION_WHEEL_API_KEY|keyEnvironmentVariable|adaptationwheel-neural-common.toml|WinReg\$HKEY|java/lang/Runtime\.exec') {throw "Forbidden release reference $path - $($Matches[0])"}
            } elseif ($path -match '/lang/(en_us|ru_ru)\.json$') {
                $text = [Text.Encoding]::UTF8.GetString($bytes)
                if ($text -match '[\u2013\u2014]') {throw "Long dash in $path"}
                if (!$isBoost -and $text -notmatch 'learning.adaptationwheel.experiment.manual.consent') {throw "Missing disclosure in $path"}
            } elseif ($bytes.Length -ge 4 -and ($bytes[0] -eq 77 -and $bytes[1] -eq 90 -or $bytes[0] -eq 80 -and $bytes[1] -eq 75 -and $bytes[2] -eq 3 -and $bytes[3] -eq 4)) {throw "Unrecognized binary payload $path"}
        } finally { $stream.Dispose();$buffer.Dispose() }
    }
    if ($nested -ne [int](!$isBoost)) {throw 'Expected exactly one Boost JAR with no extra archives'}
    $required = @('META-INF/mods.toml','META-INF/THIRD-PARTY.md')
    if ($isBoost) {
        $required += 'LICENSE'
        foreach ($notice in 'ModernFix-5.27.89-LGPL-3.0.txt','ModernFix-GPL-3.0.txt','MODERNFIX-SOURCES.md','FerriteCore-6.0.1-MIT.txt','particle_core-0.3.3-MIT.txt') {
            $required += "META-INF/licenses/$notice"
        }
    } else {
        $required += 'META-INF/LICENSE','META-INF/jarjar/metadata.json','META-INF/llama-b12855-sha256.properties','assets/adaptationwheel/lang/ru_ru.json','assets/adaptationwheel/lang/en_us.json','ru/pasha/adaptationwheel/server/WindowsModelSandbox.class'
    }
    foreach ($item in $required) { if (!$zip.GetEntry($item)) {throw "Missing $item"} }
    Write-Output "Checked $($names.Count) entries (Boost=$isBoost) in $([IO.Path]::GetFileName($Jar))"
}
$main = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $Jar).Path)
try { Test-ReleaseEntries $main $false } finally { $main.Dispose() }
