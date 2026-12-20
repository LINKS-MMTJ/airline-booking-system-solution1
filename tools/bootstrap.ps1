[CmdletBinding()]
param(
    [string]$AppArgs = '',
    [switch]$CheckOnly,
    [switch]$PrepareOnly
)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
} catch { }

$Root = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $Root

$ToolsDir   = Join-Path $Root 'tools'
$H2Version  = '2.2.224'
$H2Path     = Join-Path $Root 'lib\h2-2.2.224.jar'
$H2Sha1     = '7bdade27d8cd197d9b5ce9dc251f41d2edc5f7ad'
$VueVersion = '3.5.13'
$SrcWeb     = Join-Path $Root 'src\main\resources\web'
$SrcVue     = Join-Path $SrcWeb 'vendor\vue.global.prod.js'
$ClassesDir = Join-Path $Root 'build\classes'
$BuildWeb   = Join-Path $ClassesDir 'web'
$BuildVue   = Join-Path $BuildWeb 'vendor\vue.global.prod.js'
$MainClass  = Join-Path $ClassesDir 'com\airline\Launcher.class'

function Write-Step([string]$Text) { Write-Host ''; Write-Host ('==> ' + $Text) -ForegroundColor Cyan }
function Write-Ok([string]$Text)   { Write-Host ('    [OK]   ' + $Text) -ForegroundColor Green }
function Write-Info([string]$Text) { Write-Host ('    [INFO] ' + $Text) -ForegroundColor Gray }
function Write-Note([string]$Text) { Write-Host ('    [WARN] ' + $Text) -ForegroundColor Yellow }
function Write-Fail([string]$Text) { Write-Host ('    [FAIL] ' + $Text) -ForegroundColor Red }

function Invoke-DownloadFile {
    param([string]$Url, [string]$Destination, [string]$Label)
    Write-Info ('尝试下载 ' + $Label + ': ' + $Url)
    try {
        Invoke-WebRequest -Uri $Url -OutFile $Destination -UseBasicParsing -TimeoutSec 600
        if ((Test-Path -LiteralPath $Destination) -and ((Get-Item -LiteralPath $Destination).Length -gt 0)) {
            return $true
        }
    } catch {
        Write-Info ('下载失败: ' + $_.Exception.Message)
    }
    if (Test-Path -LiteralPath $Destination) {
        Remove-Item -LiteralPath $Destination -Force -ErrorAction SilentlyContinue
    }
    return $false
}

function Get-Sha1Lower([string]$Path) {
    return (Get-FileHash -LiteralPath $Path -Algorithm SHA1).Hash.ToLowerInvariant()
}

function Test-VueFile([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return $false }
    try { return ((Get-Item -LiteralPath $Path).Length -gt 100000) } catch { return $false }
}

function Get-JavaMajorFromOutput([string]$Text) {
    if ($Text -match 'version\s+"(\d+)(?:\.(\d+))?') {
        $major = [int]$Matches[1]
        if ($major -eq 1 -and $Matches[2]) { $major = [int]$Matches[2] }
        return $major
    }
    return 0
}

function Get-JavaMajor([string]$Exe) {
    $old = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        $lines = @(& $Exe -version 2>&1 | ForEach-Object { $_.ToString() })
        return (Get-JavaMajorFromOutput ($lines -join "`n"))
    } catch { return 0 } finally { $ErrorActionPreference = $old }
}

function Get-JavacMajor([string]$Exe) {
    $old = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        $lines = @(& $Exe -version 2>&1 | ForEach-Object { $_.ToString() })
        $text = $lines -join "`n"
        if ($text -match 'javac\s+(\d+)') { return [int]$Matches[1] }
        return (Get-JavaMajorFromOutput $text)
    } catch { return 0 } finally { $ErrorActionPreference = $old }
}

function Find-ExeUnder([string]$Dir, [string]$Name) {
    if (-not (Test-Path -LiteralPath $Dir)) { return $null }
    $hit = Get-ChildItem -LiteralPath $Dir -Recurse -File -Filter $Name -ErrorAction SilentlyContinue |
        Where-Object { $_.Directory.Name -eq 'bin' } | Select-Object -First 1
    if ($hit) { return $hit.FullName }
    return $null
}

function Test-PortInUse([int]$Port) {
    try {
        $conn = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
        if ($conn) { return $true }
    } catch { }
    $listener = $null
    try {
        $listener = New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Any, $Port)
        $listener.Start()
        return $false
    } catch {
        return $true
    } finally {
        if ($listener) { try { $listener.Stop() } catch { } }
    }
}

function Ensure-H2 {
    if (Test-Path -LiteralPath $H2Path) {
        try {
            if ((Get-Sha1Lower $H2Path) -eq $H2Sha1) {
                Write-Ok ('H2 数据库驱动已存在且校验通过 (lib\h2-' + $H2Version + '.jar)')
                return $true
            }
        } catch { }
        Write-Note 'H2 数据库驱动文件损坏（SHA-1 不匹配），需要重新下载'
        if ($CheckOnly) { return $false }
        Remove-Item -LiteralPath $H2Path -Force -ErrorAction SilentlyContinue
    } else {
        Write-Note '缺少 H2 数据库驱动 lib\h2-2.2.224.jar'
        if ($CheckOnly) { return $false }
    }
    Write-Info '开始下载 H2 数据库驱动（约 2.6 MB）...'
    $libDir = Split-Path -Parent $H2Path
    if (-not (Test-Path -LiteralPath $libDir)) { New-Item -ItemType Directory -Path $libDir -Force | Out-Null }
    $tmp = $H2Path + '.download'
    $urls = @(
        ('https://maven.aliyun.com/repository/public/com/h2database/h2/{0}/h2-{0}.jar' -f $H2Version),
        ('https://repo1.maven.org/maven2/com/h2database/h2/{0}/h2-{0}.jar' -f $H2Version)
    )
    foreach ($u in $urls) {
        if (Invoke-DownloadFile -Url $u -Destination $tmp -Label 'H2 数据库驱动') {
            try {
                if ((Get-Sha1Lower $tmp) -eq $H2Sha1) {
                    Move-Item -LiteralPath $tmp -Destination $H2Path -Force
                    Write-Ok 'H2 数据库驱动下载完成并通过 SHA-1 校验'
                    return $true
                }
            } catch { }
            Write-Note '下载文件校验失败，尝试下一个下载源'
            Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
        }
    }
    Write-Fail 'H2 数据库驱动下载失败，请检查网络连接后重试'
    return $false
}

function Ensure-Vue {
    if (Test-VueFile $SrcVue) {
        Write-Ok ('Vue 3 运行时已存在 (v' + $VueVersion + ')')
        return $true
    }
    if ($CheckOnly) {
        if (Test-VueFile $BuildVue) { return $true }
        Write-Note '缺少 Vue 3 运行时 vendor\vue.global.prod.js'
        return $false
    }
    if (Test-VueFile $BuildVue) {
        $dir = Split-Path -Parent $SrcVue
        if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Path $dir -Force | Out-Null }
        Copy-Item -LiteralPath $BuildVue -Destination $SrcVue -Force
        Write-Ok 'Vue 3 运行时已从 build\classes\web 恢复'
        return $true
    }
    Write-Info '缺少 Vue 3 运行时，开始下载（约 155 KB）...'
    $dir = Split-Path -Parent $SrcVue
    if (-not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Path $dir -Force | Out-Null }
    $urls = @(
        ('https://registry.npmmirror.com/vue/{0}/files/dist/vue.global.prod.js' -f $VueVersion),
        ('https://cdn.jsdelivr.net/npm/vue@{0}/dist/vue.global.prod.js' -f $VueVersion),
        ('https://unpkg.com/vue@{0}/dist/vue.global.prod.js' -f $VueVersion)
    )
    foreach ($u in $urls) {
        if (Invoke-DownloadFile -Url $u -Destination $SrcVue -Label 'Vue 3 运行时') {
            if (Test-VueFile $SrcVue) {
                Write-Ok 'Vue 3 运行时下载完成'
                return $true
            }
            Remove-Item -LiteralPath $SrcVue -Force -ErrorAction SilentlyContinue
        }
    }
    Write-Fail 'Vue 3 运行时下载失败，请检查网络连接后重试'
    return $false
}

function Install-PortableJava {
    param([string]$Kind)   # 'jre' or 'jdk'
    $destRoot = Join-Path $ToolsDir ('{0}-21' -f $Kind)
    if (-not (Test-Path -LiteralPath $ToolsDir)) { New-Item -ItemType Directory -Path $ToolsDir -Force | Out-Null }
    $arch = if ($env:PROCESSOR_ARCHITECTURE -match 'ARM64') { 'aarch64' } else { 'x64' }
    $label = if ($Kind -eq 'jdk') { 'JDK（含编译器）' } else { 'JRE（运行时）' }
    $sizeMb = if ($Kind -eq 'jdk') { '约 196 MB' } else { '约 47 MB' }
    Write-Info ('正在下载便携版 Temurin ' + $label + ' 21（' + $sizeMb + '，仅首次需要，不会修改系统环境）...')

    $urls = New-Object System.Collections.ArrayList
    # 1) Tsinghua TUNA mirror (fast in mainland China)
    $tunaUrl = 'https://mirrors.tuna.tsinghua.edu.cn/Adoptium/21/' + $Kind + '/' + $arch + '/windows/'
    try {
        Write-Info ('查询清华镜像: ' + $tunaUrl)
        $resp = Invoke-WebRequest -Uri $tunaUrl -UseBasicParsing -TimeoutSec 25
        $pattern = 'OpenJDK21U-' + $Kind + '_[^"''<>]*windows_hotspot_[0-9._]+\.zip'
        $names = @([regex]::Matches([string]$resp.Content, $pattern) | ForEach-Object { $_.Value } | Sort-Object -Unique)
        if ($names.Count -gt 0) {
            $pick = $names[$names.Count - 1]
            [void]$urls.Add($tunaUrl + $pick)
            Write-Info ('清华镜像文件: ' + $pick)
        }
    } catch {
        Write-Info ('清华镜像列表获取失败: ' + $_.Exception.Message)
    }
    # 2) Adoptium official API (redirects to GitHub releases)
    [void]$urls.Add('https://api.adoptium.net/v3/binary/latest/21/ga/windows/' + $arch + '/' + $Kind + '/hotspot/normal/eclipse')
    # 3) Azul CDN fallback for Windows x64 JRE
    if ($Kind -eq 'jre' -and $arch -eq 'x64') {
        [void]$urls.Add('https://cdn.azul.com/zulu/bin/zulu21.38.21-ca-jre21.0.5-win_x64.zip')
    }

    $zipPath = Join-Path $ToolsDir ('download-{0}-21.zip' -f $Kind)
    if (Test-Path -LiteralPath $zipPath) { Remove-Item -LiteralPath $zipPath -Force -ErrorAction SilentlyContinue }
    $downloaded = $false
    foreach ($u in $urls) {
        if (Invoke-DownloadFile -Url $u -Destination $zipPath -Label ('Java 21 ' + $Kind.ToUpper())) {
            $len = (Get-Item -LiteralPath $zipPath).Length
            if ($len -gt 20MB) { $downloaded = $true; break }
            Write-Info ('下载文件过小 (' + $len + ' 字节)，尝试下一个下载源')
            Remove-Item -LiteralPath $zipPath -Force -ErrorAction SilentlyContinue
        }
    }
    if (-not $downloaded) {
        throw 'Java 21 下载失败。请检查网络连接，或手动安装 JDK 21（并配置 PATH）后重试。'
    }
    Write-Info ('下载完成，正在解压到 tools\' + $Kind + '-21 ...')
    if (Test-Path -LiteralPath $destRoot) { Remove-Item -LiteralPath $destRoot -Recurse -Force -ErrorAction SilentlyContinue }
    try {
        Expand-Archive -LiteralPath $zipPath -DestinationPath $destRoot -Force
    } catch {
        if (Test-Path -LiteralPath $destRoot) { Remove-Item -LiteralPath $destRoot -Recurse -Force -ErrorAction SilentlyContinue }
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        [System.IO.Compression.ZipFile]::ExtractToDirectory($zipPath, $destRoot)
    }
    Remove-Item -LiteralPath $zipPath -Force -ErrorAction SilentlyContinue
    try { Get-ChildItem -LiteralPath $destRoot -Recurse -File | Unblock-File -ErrorAction SilentlyContinue } catch { }
    $javaExe = Find-ExeUnder $destRoot 'java.exe'
    if (-not $javaExe) { throw '解压后未找到 java.exe，Java 环境准备失败。' }
    $major = Get-JavaMajor $javaExe
    if ($major -lt 21) { throw ('便携版 Java 版本异常: ' + $major) }
    Write-Ok ('便携版 Java 21 已就绪 (tools\' + $Kind + '-21)')
    return $javaExe
}

function Show-ReadOnlyReport {
    Write-Host ''
    Write-Host '================ 环境检查报告（仅检查，不下载、不启动） ================' -ForegroundColor Cyan
    Write-Host ('项目目录 : ' + $Root)
    Write-Host ('系统环境 : ' + [System.Environment]::OSVersion.VersionString + ' / ' + $env:PROCESSOR_ARCHITECTURE + ' / PowerShell ' + $PSVersionTable.PSVersion)

    $sysJavaCmd = Get-Command java -ErrorAction SilentlyContinue
    if ($sysJavaCmd) {
        $m = Get-JavaMajor $sysJavaCmd.Source
        $tag = if ($m -ge 21) { '[OK]' } else { '[版本过低]' }
        Write-Host ('Java     : ' + $tag + ' ' + $sysJavaCmd.Source + ' (版本 ' + $m + ')')
    } else {
        Write-Host 'Java     : [缺失] 系统中未找到 java'
    }
    $sysJavacCmd = Get-Command javac -ErrorAction SilentlyContinue
    if ($sysJavacCmd) {
        $m = Get-JavacMajor $sysJavacCmd.Source
        $tag = if ($m -ge 21) { '[OK]' } else { '[版本过低]' }
        Write-Host ('javac    : ' + $tag + ' ' + $sysJavacCmd.Source + ' (版本 ' + $m + ')')
    } else {
        Write-Host 'javac    : [缺失] 系统中未找到 javac（已有编译产物时运行不需要）'
    }
    $localJava = Find-ExeUnder (Join-Path $ToolsDir 'jre-21') 'java.exe'
    if (-not $localJava) { $localJava = Find-ExeUnder (Join-Path $ToolsDir 'jdk-21') 'java.exe' }
    if ($localJava) {
        Write-Host ('便携版   : [OK] 已存在 (版本 ' + (Get-JavaMajor $localJava) + ')')
    } else {
        Write-Host '便携版   : 尚未下载（缺失 Java 21 时 Start.bat 会自动下载）'
    }

    $h2ok = $false
    if (Test-Path -LiteralPath $H2Path) {
        try { $h2ok = ((Get-Sha1Lower $H2Path) -eq $H2Sha1) } catch { }
    }
    if ($h2ok) { Write-Host 'H2 驱动  : [OK] 存在且 SHA-1 校验通过' }
    elseif (Test-Path -LiteralPath $H2Path) { Write-Host 'H2 驱动  : [损坏] SHA-1 不匹配（Start.bat 会自动重新下载）' }
    else { Write-Host 'H2 驱动  : [缺失]（Start.bat 会自动下载）' }

    if ((Test-VueFile $SrcVue) -or (Test-VueFile $BuildVue)) { Write-Host 'Vue 运行时: [OK] 已存在' }
    else { Write-Host 'Vue 运行时: [缺失]（Start.bat 会自动下载）' }

    if (Test-Path -LiteralPath $MainClass) { Write-Host '编译产物 : [OK] build\classes 已就绪' }
    else { Write-Host '编译产物 : [缺失]（Start.bat 会用 JDK 21 自动编译）' }

    $webFiles = @('index.html', 'app.js', 'styles.css', 'vendor\vue.global.prod.js')
    $webOk = $true
    foreach ($rel in $webFiles) { if (-not (Test-Path -LiteralPath (Join-Path $BuildWeb $rel))) { $webOk = $false } }
    if ($webOk) { Write-Host '前端资源 : [OK] build\classes\web 完整' }
    else { Write-Host '前端资源 : [缺失/不完整]（Start.bat 会自动补齐）' }

    $busy = @()
    foreach ($p in @(8080, 8101, 8102, 8103)) { if (Test-PortInUse $p) { $busy += $p } }
    if ($busy.Count -eq 0) { Write-Host '端口     : [OK] 8080 / 8101-8103 空闲' }
    else { Write-Host ('端口     : 被占用 ' + ($busy -join ', ')) }
    $running = $false
    try {
        $health = Invoke-WebRequest -Uri 'http://127.0.0.1:8080/api/health' -UseBasicParsing -TimeoutSec 2
        if ($health.StatusCode -eq 200 -and ([string]$health.Content) -match 'coordinator') { $running = $true }
    } catch { }
    if ($running) { Write-Host '运行状态 : [OK] 系统已在 http://localhost:8080 运行' }

    Write-Host '======================================================================' -ForegroundColor Cyan
    Write-Host '下一步：双击 Start.bat —— 已就绪的环境会直接使用，缺失项会自动联网下载并补齐后启动。'
}

# ------------------------------------------------------------------ modes

if ($CheckOnly) {
    Show-ReadOnlyReport
    exit 0
}

Write-Host ''
Write-Host '============================================================' -ForegroundColor Cyan
Write-Host '  在线机票预订系统 · 方案一（瘦客户端） 一键启动' -ForegroundColor Cyan
Write-Host '  自动检查环境与依赖，缺少时联网下载（仅首次需要）' -ForegroundColor Cyan
Write-Host '============================================================' -ForegroundColor Cyan

Write-Step '[1/4] 检查运行依赖：H2 数据库驱动、Vue 3 运行时'
$h2Ok = Ensure-H2
$vueOk = Ensure-Vue
if (-not $h2Ok -or -not $vueOk) {
    throw '运行依赖准备失败。请检查网络连接，或查看 README.md 手动准备依赖后重试。'
}

$needBuild = -not (Test-Path -LiteralPath $MainClass)
if ($needBuild) { Write-Ok '编译产物: build\classes 缺失，稍后将自动编译' }
else { Write-Ok '编译产物: build\classes 已存在' }

Write-Step '[2/4] 检查 Java 21 环境'
$javaExe = $null
$javacExe = $null
$sysJavaCmd = Get-Command java -ErrorAction SilentlyContinue
$sysJavacCmd = Get-Command javac -ErrorAction SilentlyContinue
$sysJavaMajor = 0
$sysJavacMajor = 0
if ($sysJavaCmd) { $sysJavaMajor = Get-JavaMajor $sysJavaCmd.Source }
if ($sysJavacCmd) { $sysJavacMajor = Get-JavacMajor $sysJavacCmd.Source }
$sysJavacOk = ($sysJavacCmd -and $sysJavacMajor -ge 21)

if ($sysJavaCmd -and $sysJavaMajor -ge 21) {
    $javaExe = $sysJavaCmd.Source
    Write-Ok ('检测到系统 Java ' + $sysJavaMajor + '，直接使用: ' + $javaExe)
    if ($needBuild) {
        if ($sysJavacOk) {
            $javacExe = $sysJavacCmd.Source
            Write-Ok ('检测到系统 javac ' + $sysJavacMajor + '，可用于编译')
        } else {
            Write-Info '系统缺少 JDK 21 编译器（javac）；为编译程序，将下载便携版 JDK 21...'
            $javaExe = Install-PortableJava -Kind 'jdk'
            $candidate = Join-Path (Split-Path -Parent $javaExe) 'javac.exe'
            if (Test-Path -LiteralPath $candidate) { $javacExe = $candidate }
        }
    }
} else {
    if ($sysJavaCmd) { Write-Info ('系统 Java 版本为 ' + $sysJavaMajor + '，低于所需的 21') }
    else { Write-Info '系统中未找到 Java' }

    $localJdkJava = Find-ExeUnder (Join-Path $ToolsDir 'jdk-21') 'java.exe'
    $localJreJava = Find-ExeUnder (Join-Path $ToolsDir 'jre-21') 'java.exe'
    if ($localJdkJava -and (Get-JavaMajor $localJdkJava) -ge 21) {
        $javaExe = $localJdkJava
        $candidate = Join-Path (Split-Path -Parent $javaExe) 'javac.exe'
        if (Test-Path -LiteralPath $candidate) { $javacExe = $candidate }
        Write-Ok '检测到已下载的便携版 JDK 21，直接使用'
    } elseif (-not $needBuild -and $localJreJava -and (Get-JavaMajor $localJreJava) -ge 21) {
        $javaExe = $localJreJava
        Write-Ok '检测到已下载的便携版 JRE 21，直接使用'
    } else {
        $needJdk = $needBuild -and (-not $sysJavacOk)
        if ($needJdk) {
            $javaExe = Install-PortableJava -Kind 'jdk'
            $candidate = Join-Path (Split-Path -Parent $javaExe) 'javac.exe'
            if (Test-Path -LiteralPath $candidate) { $javacExe = $candidate }
        } else {
            $javaExe = Install-PortableJava -Kind 'jre'
            if ($needBuild -and $sysJavacOk) { $javacExe = $sysJavacCmd.Source }
        }
    }
}
if (-not $javaExe) { throw '未能准备 Java 21 运行环境。' }

Write-Step '[3/4] 检查并准备程序文件与前端资源'
if ($needBuild) {
    if (-not $javacExe -or -not (Test-Path -LiteralPath $javacExe)) {
        throw '缺少 JDK 21 编译器 javac，无法编译程序。请安装 JDK 21 后重试。'
    }
    $javaSrcDir = Join-Path $Root 'src\main\java'
    $javaFiles = @(Get-ChildItem -LiteralPath $javaSrcDir -Recurse -File -Filter '*.java' -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName })
    if ($javaFiles.Count -eq 0) { throw 'src\main\java 下未找到 Java 源码，无法编译。' }
    if (-not (Test-Path -LiteralPath $ClassesDir)) { New-Item -ItemType Directory -Path $ClassesDir -Force | Out-Null }
    Write-Info ('正在编译 ' + $javaFiles.Count + ' 个 Java 源文件（--release 21）...')
    & $javacExe -encoding UTF-8 --release 21 -cp $H2Path -d $ClassesDir @javaFiles
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $MainClass)) {
        throw ('Java 编译失败（退出码 ' + $LASTEXITCODE + '）。')
    }
    Write-Ok 'Java 编译完成'
}

$webFiles = @('index.html', 'app.js', 'styles.css', 'vendor\vue.global.prod.js')
$webOk = $true
foreach ($rel in $webFiles) {
    if (-not (Test-Path -LiteralPath (Join-Path $BuildWeb $rel))) { $webOk = $false }
}
if (-not $webOk) {
    $srcIndex = Join-Path $SrcWeb 'index.html'
    if (-not (Test-Path -LiteralPath $srcIndex)) {
        throw '前端资源缺失（src\main\resources\web 与 build\classes\web 均不完整）。'
    }
    if (-not (Test-Path -LiteralPath $BuildWeb)) { New-Item -ItemType Directory -Path $BuildWeb -Force | Out-Null }
    Copy-Item -Path (Join-Path $SrcWeb '*') -Destination $BuildWeb -Recurse -Force
    Write-Ok '前端资源已复制到 build\classes\web'
} else {
    Write-Ok '编译产物与前端资源完整'
}

$runtimeFiles = @(
    @{ Name = '启动类 build\classes\com\airline\Launcher.class'; Path = $MainClass },
    @{ Name = '前端页面 build\classes\web\index.html'; Path = (Join-Path $BuildWeb 'index.html') },
    @{ Name = '前端脚本 build\classes\web\app.js'; Path = (Join-Path $BuildWeb 'app.js') },
    @{ Name = '前端样式 build\classes\web\styles.css'; Path = (Join-Path $BuildWeb 'styles.css') },
    @{ Name = 'Vue 运行时 build\classes\web\vendor\vue.global.prod.js'; Path = $BuildVue },
    @{ Name = 'H2 驱动 lib\h2-2.2.224.jar'; Path = $H2Path }
)
foreach ($rf in $runtimeFiles) {
    if (-not (Test-Path -LiteralPath $rf.Path)) { throw ('运行文件不完整，缺少: ' + $rf.Name) }
}

if ($PrepareOnly) {
    Write-Host ''
    Write-Ok '环境与运行文件已准备完毕（-PrepareOnly 模式：不检查端口、不启动服务）。'
    exit 0
}

Write-Step '[4/4] 检查端口并启动系统'
$noBrowser = ($AppArgs -match '--no-browser')
$helpOnly = ($AppArgs -match '(--help|-h)')

if ($helpOnly) {
    Write-Info '仅显示启动帮助信息，不检查端口。'
} else {
    $alreadyRunning = $false
    try {
        $health = Invoke-WebRequest -Uri 'http://127.0.0.1:8080/api/health' -UseBasicParsing -TimeoutSec 2
        if ($health.StatusCode -eq 200 -and ([string]$health.Content) -match 'coordinator') { $alreadyRunning = $true }
    } catch { }

    if ($alreadyRunning) {
        Write-Ok '检测到系统已经在运行 (http://localhost:8080)，无需重复启动。'
        if (-not $noBrowser) {
            Write-Info '正在为你打开浏览器...'
            try { Start-Process 'http://localhost:8080' } catch { }
        }
        exit 0
    }

    $busy = @()
    foreach ($p in @(8080, 8101, 8102, 8103)) {
        if (Test-PortInUse $p) { $busy += $p }
    }
    if ($busy.Count -gt 0) {
        Write-Fail ('端口被占用: ' + ($busy -join ', '))
        Write-Info '这通常是上一次启动的程序窗口还没有关闭。请关闭旧窗口（或在任务管理器结束 java.exe）后重新双击 Start.bat。'
        exit 1
    }
}

$launchArgs = @('-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8', '-cp', 'build\classes;lib\*', 'com.airline.Launcher')
$trimmedArgs = $AppArgs.Trim()
if ($trimmedArgs.Length -gt 0) {
    $launchArgs += ($trimmedArgs -split '\s+')
}
Write-Info ('使用 Java: ' + $javaExe)
if ($trimmedArgs.Length -gt 0) {
    Write-Info ('附加参数: ' + $trimmedArgs)
} else {
    Write-Info '启动后会自动打开默认浏览器；按 Ctrl+C 或关闭本窗口可停止服务。'
}
& $javaExe @launchArgs
$exitCode = $LASTEXITCODE
if ($exitCode -ne 0) {
    Write-Fail ('程序异常退出，退出码: ' + $exitCode + '。请查看上方错误信息。')
    exit $exitCode
}
exit 0
