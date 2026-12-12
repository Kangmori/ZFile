<#
.SYNOPSIS
  Cross-compile official 7-Zip console (7zz, Alone2 bundle) for Android -> libp7zbin.so

.DESCRIPTION
  The 7-Zip tree ships only nmake / GNU make makefiles (no CMakeLists), and this
  machine has no GNU make, so this script re-implements the build in PowerShell:

    1. parses the official makefiles (Alone2/makefile.gcc + Bundles/Format7zF/Arc_gcc.mak
       + 7zip_gcc.mak object->source rules) to get the exact object / source list,
       exactly as `make -f makefile.gcc` would (non-MINGW, non-ST_MODE, no ASM);
    2. compiles every .c/.cpp with the NDK clang driver directly (--target=...);
    3. links a PIE executable with the NDK lld, statically linked libc++/libc++abi,
       16 KB max-page-size (Android 15+ requirement);
    4. strips and (optionally) verifies the result.

  Output is named libp7zbin.so because Android's packaging rules only extract
  files matching lib*.so from jniLibs; the file itself is a plain ELF executable.

.PARAMETER Abi
  arm64-v8a (default) or armeabi-v7a

.PARAMETER Ndk
  NDK root (the one containing toolchains\llvm\prebuilt\...)

.PARAMETER SrcDir
  Extracted 7-Zip source root (the dir containing C\, CPP\, DOC\)

.PARAMETER OutFile
  Destination file. Default: <repo>\app\src\main\jniLibs\<Abi>\libp7zbin.so

.PARAMETER ApiLevel
  Android API level used as the clang target suffix (default 24)

.PARAMETER Throttle
  Parallel compiler processes (default 8)

.PARAMETER KeepObjects
  Do not delete the intermediate object directory

.PARAMETER NoStrip
  Keep symbols (debugging only; the shipped artifact is stripped)

.PARAMETER Force
  Recompile everything, ignoring timestamps

.PARAMETER Verify
  Run the acceptance checks (readelf -h/-lW/-dW, nm, strings, size) after linking

.EXAMPLE
  pwsh -File build-7zip-android.ps1 -Abi arm64-v8a -Verify

.EXAMPLE
  pwsh -File tools/build-7zip-android.ps1 -SrcDir D:\7zip-src -Verify
#>
[CmdletBinding()]
param(
  [ValidateSet('arm64-v8a', 'armeabi-v7a', 'x86_64', 'x86')]
  [string]$Abi = 'arm64-v8a',

  [string]$Ndk = (Join-Path $env:ANDROID_HOME 'ndk'),

  [string]$SrcDir = (Join-Path (Split-Path $PSScriptRoot -Parent) '7zip-src'),

  [string]$OutFile,

  [int]$ApiLevel = 24,

  [int]$Throttle = 8,

  [switch]$KeepObjects,
  [switch]$NoStrip,
  [switch]$Force,
  [switch]$Verify
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version 2.0

# ---------------------------------------------------------------- ABI mapping
$abiMap = @{
  'arm64-v8a'   = @{ Triple = 'aarch64-linux-android';      Clang = 'aarch64-linux-android{0}-clang';      ClangXX = 'aarch64-linux-android{0}-clang++' }
  'armeabi-v7a' = @{ Triple = 'armv7a-linux-androideabi';   Clang = 'armv7a-linux-androideabi{0}-clang';   ClangXX = 'armv7a-linux-androideabi{0}-clang++' }
  'x86_64'      = @{ Triple = 'x86_64-linux-android';       Clang = 'x86_64-linux-android{0}-clang';       ClangXX = 'x86_64-linux-android{0}-clang++' }
  'x86'         = @{ Triple = 'i686-linux-android';         Clang = 'i686-linux-android{0}-clang';         ClangXX = 'i686-linux-android{0}-clang++' }
}
$abiInfo = $abiMap[$Abi]
$target  = '{0}{1}' -f $abiInfo.Triple, $ApiLevel

# Resolve the NDK: accept either a versioned ndk dir or the ndk/ parent,
# in which case the highest installed version is used.
if (-not (Test-Path (Join-Path $Ndk 'toolchains'))) {
  if ((Test-Path $Ndk) -and (Get-ChildItem $Ndk -Directory -ErrorAction SilentlyContinue)) {
    $candidates = Get-ChildItem $Ndk -Directory | Where-Object {
      Test-Path (Join-Path $_.FullName 'toolchains') } | Sort-Object {
      try { [version](($_.Name -split '-')[0]) } catch { [version]'0.0' } }
    if ($candidates) {
      $Ndk = $candidates[-1].FullName
      Write-Host "   ndk    : $Ndk"
    }
  }
}

$toolBin  = Join-Path $Ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin'
$clang    = Join-Path $toolBin 'clang.exe'
$clangXX  = Join-Path $toolBin 'clang++.exe'
$readelf  = Join-Path $toolBin 'llvm-readelf.exe'
$nm       = Join-Path $toolBin 'llvm-nm.exe'
$strip    = Join-Path $toolBin 'llvm-strip.exe'
$strings  = Join-Path $toolBin 'llvm-strings.exe'

foreach ($t in @($clang, $clangXX, $readelf)) {
  if (-not (Test-Path $t)) { throw "missing tool: $t" }
}

# sysroot lib dir for the static C++ runtime
switch ($Abi) {
  'arm64-v8a'   { $sysLib = 'aarch64-linux-android' }
  'armeabi-v7a' { $sysLib = 'arm-linux-androideabi' }
  'x86_64'      { $sysLib = 'x86_64-linux-android' }
  'x86'         { $sysLib = 'i686-linux-android' }
}
$libDir       = Join-Path $Ndk "toolchains\llvm\prebuilt\windows-x86_64\sysroot\usr\lib\$sysLib"
$libCppStatic = Join-Path $libDir 'libc++_static.a'
$libCppAbi    = Join-Path $libDir 'libc++abi.a'
foreach ($t in @($libCppStatic, $libCppAbi)) {
  if (-not (Test-Path $t)) { throw "missing static runtime: $t" }
}

# ---------------------------------------------------------------- paths
$SrcDir   = (Resolve-Path $SrcDir).Path
$bundle   = Join-Path $SrcDir 'CPP\7zip\Bundles\Alone2'
$arcMak   = Join-Path $SrcDir 'CPP\7zip\Bundles\Format7zF\Arc_gcc.mak'
$gccMak   = Join-Path $SrcDir 'CPP\7zip\7zip_gcc.mak'
$lzmaMak  = Join-Path $SrcDir 'CPP\7zip\LzmaDec_gcc.mak'
foreach ($f in @((Join-Path $bundle 'makefile.gcc'), $arcMak, $gccMak, $lzmaMak)) {
  if (-not (Test-Path $f)) { throw "source tree incomplete, missing: $f" }
}

if (-not $OutFile) {
  $repo    = Split-Path $PSScriptRoot -Parent
  $OutFile = Join-Path $repo "app\src\main\jniLibs\$Abi\libp7zbin.so"
}
$outFull = [IO.Path]::GetFullPath($OutFile)
$objDir  = Join-Path (Split-Path $PSScriptRoot -Parent) "build\obj\$Abi"

Write-Host "== 7-Zip -> Android ($Abi) ==" -ForegroundColor Cyan
Write-Host "   source : $SrcDir"
Write-Host "   ndk    : $Ndk"
Write-Host "   target : $target"
Write-Host "   objects: $objDir"
Write-Host "   output : $outFull"

# ---------------------------------------------------------------- makefile parsing
function Expand-MakeVars {
  param([string]$Text, [hashtable]$Vars)
  for ($i = 0; $i -lt 25; $i++) {
    $prev = $Text
    $cb = [System.Text.RegularExpressions.MatchEvaluator] {
      param($m)
      $v = $Vars[$m.Groups[1].Value]
      if ($null -eq $v) { '' } else { [string]$v }
    }
    $Text = [regex]::Replace($Text, '\$\((\w+)\)', $cb)
    if ($Text -eq $prev) { break }
  }
  return $Text
}

$vars = @{}
foreach ($mak in @((Join-Path $bundle 'makefile.gcc'), $arcMak, $lzmaMak)) {
  $lines = [IO.File]::ReadAllLines($mak)
  $i = 0
  while ($i -lt $lines.Count) {
    $line = $lines[$i]
    # join make continuations
    while ($line.TrimEnd().EndsWith('\') -and ($i + 1) -lt $lines.Count) {
      $line = $line.TrimEnd()
      $line = $line.Substring(0, $line.Length - 1)
      $i++
      $line += ' ' + $lines[$i]
    }
    $i++
    if ($line -match '^\s*#' -or $line.Trim() -eq '') { continue }
    if ($line -match '^(?<n>[A-Za-z0-9_]+)\s*(?<op>=|\+=)\s*(?<v>.*)$') {
      $n = $Matches['n']; $op = $Matches['op']; $v = $Matches['v'].Trim()
      if ($op -eq '+=' -and $vars.ContainsKey($n)) {
        $vars[$n] = ($vars[$n] + ' ' + $v)
      } else {
        $vars[$n] = $v
      }
    }
  }
}

# object -> source map, from the explicit rules in 7zip_gcc.mak
# (rules for .asm/.S are dropped: we build without assembly sources)
$objMap = @{}
foreach ($line in [IO.File]::ReadAllLines($gccMak)) {
  if ($line -match '^\$O/(?<obj>[A-Za-z0-9_.]+)\.o:\s+(?<src>\S+\.(?:cpp|c|cc))') {
    $obj = $Matches['obj']; $srcRel = $Matches['src']
    if (-not $objMap.ContainsKey($obj)) {
      $abs = [IO.Path]::GetFullPath((Join-Path $bundle $srcRel))
      if (Test-Path $abs) { $objMap[$obj] = $abs }
    }
  }
}

# The makefiles only carry these when USE_ASM / IS_ARM64 is set (LzmaDecOpt.S is
# assembly); this build is pure C, so drop the asm-only object groups explicitly.
$vars['LZMA_DEC_OPT_OBJS'] = ''
$vars['USE_ASM'] = ''
$vars['USE_LZMA_DEC_ASM'] = ''

# the same groups makefile.gcc composes into OBJS
$rootGroups = @('ARC_OBJS', 'SYS_OBJS', 'UI_COMMON_OBJS', 'CONSOLE_OBJS',
                'COMMON_OBJS_2', 'WIN_OBJS_2', '7ZIP_COMMON_OBJS_2')
$objNames = New-Object System.Collections.Generic.List[string]
foreach ($g in $rootGroups) {
  if (-not $vars.ContainsKey($g)) { throw "makefile variable not found: $g" }
  $expanded = Expand-MakeVars -Text $vars[$g] -Vars $vars
  foreach ($m in [regex]::Matches($expanded, '\$O/([A-Za-z0-9_.]+)\.o')) {
    $objNames.Add($m.Groups[1].Value)
  }
}
$objNames = $objNames | Select-Object -Unique

$missing = @($objNames | Where-Object { -not $objMap.ContainsKey($_) })
if ($missing.Count) { throw ("no source rule for: " + ($missing -join ', ')) }
Write-Host ("   objects: {0}" -f $objNames.Count)

# ---------------------------------------------------------------- flags
$includeDirs = @(
  $SrcDir,
  (Join-Path $SrcDir 'C'),
  (Join-Path $SrcDir 'CPP'),
  (Join-Path $SrcDir 'CPP\include'),
  (Join-Path $SrcDir 'CPP\myWindows'),
  $bundle
) | Where-Object { Test-Path $_ } | ForEach-Object { "-I$_" }

$defines = @(
  '-DNDEBUG',
  '-D_REENTRANT',
  '-D_FILE_OFFSET_BITS=64',
  '-D_LARGEFILE_SOURCE',
  # makefile.gcc passes this to Main.cpp (CONSOLE_VARIANT_FLAGS); only Main.cpp
  # reads it (program name / -scrc hasher list), defining it globally is harmless
  '-DZ7_PROG_VARIANT_Z'
)

$commonFlags = @(
  ('--target=' + $target),
  '-O2',
  '-fPIE',
  '-fPIC',
  '-ffunction-sections',
  '-fdata-sections',
  '-fno-strict-aliasing',
  '-Wall', '-Wno-unused-variable', '-Wno-unused-but-set-variable',
  '-Wno-unused-function', '-Wno-sign-compare', '-Wno-format',
  '-Wno-deprecated-declarations', '-Wno-unknown-warning-option'
) + $defines + $includeDirs

$cFlags   = $commonFlags + @('-std=gnu17')
$cxxFlags = @(
  ('--target=' + $target),
  '-O2',
  '-fPIE',
  '-fPIC',
  '-ffunction-sections',
  '-fdata-sections',
  '-fno-strict-aliasing'
) + $defines + $includeDirs + @('-std=gnu++17')

New-Item -ItemType Directory -Force -Path $objDir | Out-Null
New-Item -ItemType Directory -Force -Path (Split-Path $outFull -Parent) | Out-Null

# ---------------------------------------------------------------- compile
$work = foreach ($o in $objNames) {
  $src = $objMap[$o]
  $obj = Join-Path $objDir ($o + '.o')
  $isC = $src -match '\.c$'
  [pscustomobject]@{
    Obj   = $o
    Src   = $src
    Out   = $obj
    IsC   = $isC
    Fresh = (-not $Force) -and (Test-Path $obj) -and
            ((Get-Item $obj).LastWriteTimeUtc -gt (Get-Item $src).LastWriteTimeUtc)
  }
}

$todo = @($work | Where-Object { -not $_.Fresh })
Write-Host ("   compiling {0} file(s) in parallel (throttle {1})..." -f $todo.Count, $Throttle)

$compileCtx = @{
  Clang   = $clang
  ClangXX = $clangXX
  CFlags  = $cFlags
  XXFlags = $cxxFlags
}

if ($todo.Count -gt 0) {
  $results = $todo | ForEach-Object -Parallel {
    $ctx = $using:compileCtx
    $exe = if ($_.IsC) { $ctx.Clang } else { $ctx.ClangXX }
    $flags = if ($_.IsC) { $ctx.CFlags } else { $ctx.XXFlags }
    $argList = @($flags) + @('-c', $_.Src, '-o', $_.Out)
    $log = & $exe @argList 2>&1
    [pscustomobject]@{
      Obj  = $_.Obj
      Src  = $_.Src
      Exit = $LASTEXITCODE
      Log  = (($log | Out-String).Trim())
    }
  } -ThrottleLimit $Throttle

  $failed = @($results | Where-Object { $_.Exit -ne 0 })
  if ($failed.Count) {
    foreach ($f in $failed) {
      Write-Host ("[FAIL] {0}  <- {1}" -f $f.Obj, $f.Src) -ForegroundColor Red
      Write-Host $f.Log -ForegroundColor DarkRed
    }
    throw ("{0} of {1} translation units failed" -f $failed.Count, $todo.Count)
  }
}

$objFiles = @($work | ForEach-Object { $_.Out })
$stillMissing = @($objFiles | Where-Object { -not (Test-Path $_) })
if ($stillMissing.Count) { throw ("object files missing: " + ($stillMissing -join ', ')) }

# ---------------------------------------------------------------- link
$linkFlags = @(
  ('--target=' + $target),
  '-pie',
  '-fPIE',
  # statically link the C++ runtime: do not let the Android driver add -lc++
  '-nostdlib++',
  '-Wl,-z,max-page-size=16384',
  '-Wl,-z,common-page-size=16384',
  '-Wl,--gc-sections',
  '-Wl,-z,noexecstack',
  '-Wl,--export-dynamic-symbol=main',
  '-Wl,--exclude-libs,libc++_static.a',
  '-Wl,--exclude-libs,libc++abi.a',
  '-Wl,--no-undefined',
  '-o', $outFull
)

$linkArgs = @('-fuse-ld=lld') + $linkFlags + $objFiles + @(
  $libCppStatic, $libCppAbi,
  '-lm', '-ldl'
)

Write-Host '   linking ...'
$linkLog = & $clangXX @linkArgs 2>&1
if ($LASTEXITCODE -ne 0) {
  Write-Host (($linkLog | Out-String)) -ForegroundColor Red
  throw 'link failed'
}
if ($linkLog) { Write-Host (($linkLog | Out-String).Trim()) -ForegroundColor DarkYellow }

if (-not $NoStrip) {
  & $strip '--strip-unneeded' $outFull
  if ($LASTEXITCODE -ne 0) { throw 'strip failed' }
}

if (-not $KeepObjects) {
  # the object directory is intentionally kept for incremental rebuilds; pass
  # -KeepObjects to make that explicit, or delete it by hand for a clean tree
}

$size = (Get-Item $outFull).Length
Write-Host ("   wrote {0} ({1:N2} MB)" -f $outFull, ($size / 1MB)) -ForegroundColor Green

# ---------------------------------------------------------------- verify
if ($Verify) {
  $checks = New-Object System.Collections.Generic.List[object]
  function Add-Check {
    param([string]$Name, [bool]$Pass, [string]$Detail)
    $script:checks.Add([pscustomobject]@{ Name = $Name; Pass = $Pass; Detail = $Detail })
  }

  Write-Host ''
  Write-Host '=== llvm-readelf -h ===' -ForegroundColor Cyan
  $hdr = & $readelf -h $outFull
  $hdr
  $typeLine = ($hdr | Select-String 'Type:').Line
  $machineLine = ($hdr | Select-String 'Machine:').Line
  $wantMachine = @{ 'arm64-v8a' = 'AArch64'; 'armeabi-v7a' = 'ARM'; 'x86_64' = 'X86-64'; 'x86' = '80386' }[$Abi]
  Add-Check 'ELF type is DYN (PIE)'        ($typeLine -match 'DYN') ($typeLine.Trim())
  Add-Check ("Machine is $wantMachine")    ($machineLine -match [regex]::Escape($wantMachine)) ($machineLine.Trim())

  Write-Host ''
  Write-Host '=== llvm-readelf -lW (program headers) ===' -ForegroundColor Cyan
  $phdr = & $readelf -lW $outFull
  $phdr
  $loads = @($phdr | Where-Object { $_ -match '^\s+LOAD' })
  $aligns = @($loads | ForEach-Object { ($_ -split '\s+')[-1] })
  Add-Check 'every LOAD segment Align = 0x4000' (($loads.Count -gt 0) -and (@($aligns | Where-Object { $_ -ne '0x4000' }).Count -eq 0)) ("aligns: " + ($aligns -join ', '))
  Add-Check 'no TEXTREL in dynamic section' (-not ((& $readelf -dW $outFull) -match 'TEXTREL')) ''

  Write-Host ''
  Write-Host '=== llvm-readelf -dW (dynamic section, NEEDED) ===' -ForegroundColor Cyan
  $dyn = & $readelf -dW $outFull
  $dyn
  $needed = @($dyn | Select-String 'NEEDED' | ForEach-Object { if ($_ -match '\[(.+?)\]') { $Matches[1] } })
  $allowed = @('libc.so', 'libm.so', 'libdl.so', 'liblog.so', 'libz.so')
  $badNeeded = @($needed | Where-Object { $allowed -notcontains $_ })
  Add-Check 'NEEDED limited to libc/libm/libdl/liblog' (@($badNeeded).Count -eq 0) ("needed: " + ($needed -join ', '))
  Add-Check 'no libc++_shared.so dependency' ($needed -notcontains 'libc++_shared.so') ''

  Write-Host ''
  Write-Host '=== llvm-nm -D --defined-only ===' -ForegroundColor Cyan
  $dynsyms = & $nm -D --defined-only $outFull
  $dynsyms | Select-Object -First 10
  Add-Check 'dynamic symbol table is not empty' (@($dynsyms).Count -gt 0) ("count: " + @($dynsyms).Count)
  Add-Check 'dynamic symbol table exports main' (@($dynsyms -match '\bmain$').Count -gt 0) ''

  $mb = $size / 1MB
  Add-Check 'size between 1.0 and 4.0 MB (stripped)' (($mb -ge 1.0) -and ($mb -le 4.0)) ("{0:N2} MB" -f $mb)

  Write-Host ''
  Write-Host '=== llvm-strings probes ===' -ForegroundColor Cyan
  $strs = & $strings $outFull
  $has7z = @($strs | Select-String '7-Zip').Count -gt 0
  $hasOk = @($strs | Select-String 'Everything is Ok').Count -gt 0
  $strs | Select-String -Pattern 'Everything is Ok|7-Zip \(' | Select-Object -First 3
  Add-Check "contains '7-Zip'" $has7z ''
  Add-Check "contains 'Everything is Ok'" $hasOk ''

  Write-Host ''
  Write-Host '=== summary ===' -ForegroundColor Cyan
  $checks | Format-Table -AutoSize Name, Pass, Detail | Out-String -Width 200 | Write-Host
  $failedChecks = @($checks | Where-Object { -not $_.Pass })
  if ($failedChecks.Count) {
    Write-Host ("FAILED: " + (($failedChecks | ForEach-Object { $_.Name }) -join '; ')) -ForegroundColor Red
    exit 2
  }
  Write-Host 'ALL CHECKS PASSED' -ForegroundColor Green
}
