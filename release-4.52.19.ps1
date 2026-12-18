param(
    [string]$Gradle = (Join-Path $PSScriptRoot 'gradlew.bat'),
    [string]$InitScript,
    [switch]$OnlineTrainedOnly
)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$gradleOptions = @('--offline','--console=plain')
if ($InitScript) { $gradleOptions += @('-I',(Resolve-Path -LiteralPath $InitScript).Path) }
$versionMatch = [regex]::Match([IO.File]::ReadAllText((Join-Path $root 'build.gradle')), "(?m)^version = '([0-9]+\.[0-9]+\.[0-9]+)'\s*$")
if (!$versionMatch.Success) { throw 'Expected a numeric release version in build.gradle.' }
$releaseVersion = $versionMatch.Groups[1].Value
if ($releaseVersion -ne '4.52.19') { throw 'This script packages 4.52.19.' }
$OutputDirectory = "dist/$releaseVersion"
$dist = (New-Item -ItemType Directory -Force (Join-Path $root $OutputDirectory)).FullName
$logs = (New-Item -ItemType Directory -Force (Join-Path $root 'artifacts/build-4.52.19')).FullName
$boost = Join-Path $root 'embedded/adapt-boost-1.20.1-forge-1.8.7.jar'
$boostHash = (Get-FileHash -LiteralPath $boost -Algorithm SHA256).Hash
Add-Type -AssemblyName System.IO.Compression.FileSystem

function Read-Entry($archive, [string]$entryPath) {
    $entry = $archive.GetEntry($entryPath)
    if ($null -eq $entry) { throw "Required entry missing: $entryPath" }
    $reader = [IO.StreamReader]::new($entry.Open())
    try { return $reader.ReadToEnd() }
    finally { $reader.Dispose() }
}

Push-Location -LiteralPath $root
try {
    $variants = if ($OnlineTrainedOnly) { @('trained-online') } else { @('trained-online','trained','untrained-online','untrained') }
    $outputs = [Collections.Generic.List[string]]::new()
    foreach ($variant in $variants) {
        $online = $variant.EndsWith('-online').ToString().ToLowerInvariant()
        $trained = $variant.StartsWith('trained').ToString().ToLowerInvariant()
        $name = "adaptation-wheel-1.20.1-$releaseVersion-$variant.jar"
        $log = Join-Path $logs "build-$releaseVersion-$variant.log"
        $tasks = @('clean','build')
        if ($online -eq 'true') { $tasks += 'neuralTransportTest' }
        & $Gradle @gradleOptions "-PneuralOnline=$online" "-PpretrainedKnowledge=$trained" @tasks *> $log
        if ($LASTEXITCODE -ne 0) { Get-Content -LiteralPath $log -Tail 40; throw "Gradle failed for $variant." }
        $jar = Join-Path $root "build/libs/$name"
        $archive = [IO.Compression.ZipFile]::OpenRead($jar)
        try {
            if ((Read-Entry $archive 'META-INF/adaptation-analysis.properties').Trim() -ne "online=$online") { throw "Wrong advisor flavor: $variant" }
            if ((Read-Entry $archive 'META-INF/adaptation-learning.properties') -notmatch "(?m)^pretrained=$trained\s*$") { throw "Wrong training marker: $variant" }
            if (($null -ne $archive.GetEntry('knowledge/pretrained-v1.json')) -ne ($trained -eq 'true')) { throw "Wrong model data: $variant" }
            if ((Read-Entry $archive 'META-INF/mods.toml') -notmatch [regex]::Escape("version=`"$releaseVersion`"")) { throw "Wrong mods.toml version: $variant" }
            if ((Read-Entry $archive 'META-INF/MANIFEST.MF') -notmatch "(?m)^Implementation-Version: $([regex]::Escape($releaseVersion))\s*$") { throw "Wrong manifest version: $variant" }
            $zipPath = 'META-INF/jarjar/adapt-boost-1.20.1-forge-1.8.7.jar'
            $nested = $archive.GetEntry($zipPath)
            if ($null -eq $nested) { throw "Boost missing: $variant" }
            $stream = $nested.Open()
            $sha256 = [Security.Cryptography.SHA256]::Create()
            try { $actual = [BitConverter]::ToString($sha256.ComputeHash($stream)).Replace('-','') }
            finally { $stream.Dispose(); $sha256.Dispose() }
            if ($actual -ne $boostHash) { throw "Nested Boost bytes changed: $variant" }
        } finally { $archive.Dispose() }
        & (Join-Path $root 'verify-4.52.19.ps1') -Jar $jar
        $destination = Join-Path $dist $name
        Copy-Item -LiteralPath $jar -Destination $destination -Force
        $outputs.Add($destination)
        Get-FileHash -LiteralPath $destination -Algorithm SHA256
    }
    $checksums = foreach ($output in $outputs) {
        "$( (Get-FileHash -LiteralPath $output -Algorithm SHA256).Hash.ToLowerInvariant() )  $([IO.Path]::GetFileName($output))"
    }
    if (!$OnlineTrainedOnly) {
        [IO.File]::WriteAllLines((Join-Path $dist 'SHA256SUMS.txt'), [string[]]$checksums)
    }
} finally { Pop-Location }
