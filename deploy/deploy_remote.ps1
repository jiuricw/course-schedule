# 课程表 · 远程一键部署（在你自己的电脑上运行）
#
# 买好服务器后，在项目根目录运行：
#
#   powershell -ExecutionPolicy Bypass -File deploy\deploy_remote.ps1 -Server 1.2.3.4
#
# 流程：连通性检查 → 装 SSH 密钥（只需输一次密码）→ 传文件 → 装服务 → 推课表
#
# 如果服务器已经导入了本机公钥（腾讯云创建实例时选「密钥对」），
# 全程不需要输密码。

param(
    [Parameter(Mandatory = $true)][string]$Server,
    [string]$User = "root",
    [int]$Port = 22,
    [int]$AppPort = 8765,
    [string]$KeyPath = "$env:USERPROFILE\.ssh\id_ed25519"
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$RemoteDir = "/opt/course-table-src"

function Say($m) { Write-Host "  $m" -ForegroundColor Cyan }
function Ok($m)  { Write-Host "  $m" -ForegroundColor Green }
function Bad($m) { Write-Host "  $m" -ForegroundColor Red }

Write-Host ""
Write-Host "==============================================" -ForegroundColor Yellow
Write-Host "  课程表 · 部署到 $Server" -ForegroundColor Yellow
Write-Host "==============================================" -ForegroundColor Yellow

foreach ($cmd in @("ssh", "scp")) {
    if (-not (Get-Command $cmd -ErrorAction SilentlyContinue)) {
        Bad "找不到 $cmd。Windows 设置 → 应用 → 可选功能 → 添加 OpenSSH 客户端。"
        exit 1
    }
}

Say "检查 ${Server}:${Port} 连通性..."
$open = Test-NetConnection -ComputerName $Server -Port $Port -InformationLevel Quiet -WarningAction SilentlyContinue
if (-not $open) {
    Bad "连不上 ${Server}:${Port}"
    Bad "  1. 实例是否已启动、IP 是否填对"
    Bad "  2. 腾讯云轻量「防火墙」是否放行 22 端口"
    Bad "  3. 本地网络是否有限制"
    exit 1
}
Ok "端口通"

# 基础参数（先不带密钥，第一次需要密码）
$Base = @("-p", "$Port", "-o", "StrictHostKeyChecking=accept-new", "-o", "ConnectTimeout=20")

# ---------- 安装公钥，让后续操作免密 ----------
$pubFile = "$KeyPath.pub"
$useKey = $false
if (Test-Path $pubFile) {
    $pub = (Get-Content $pubFile -Raw).Trim()
    Say "安装 SSH 密钥到服务器（如果提示密码，就是服务器的 root 密码，只输一次）..."
    $install = "mkdir -p ~/.ssh && chmod 700 ~/.ssh && touch ~/.ssh/authorized_keys && (grep -qxF '$pub' ~/.ssh/authorized_keys || echo '$pub' >> ~/.ssh/authorized_keys) && chmod 600 ~/.ssh/authorized_keys && echo KEY_INSTALLED"
    $res = ssh @Base "$User@$Server" $install 2>&1
    if ($res -match "KEY_INSTALLED") {
        Ok "密钥已安装，后续免密"
        $useKey = $true
    } else {
        Bad "密钥安装没成功，继续用密码（每次都要输）"
        Write-Host "    输出: $res" -ForegroundColor DarkGray
    }
} else {
    Say "本地没有 SSH 密钥，全程使用密码"
}

$Ssh = @("-p", "$Port", "-o", "StrictHostKeyChecking=accept-new", "-o", "ConnectTimeout=20")
if ($useKey) {
    $Ssh += @("-i", $KeyPath, "-o", "IdentitiesOnly=yes", "-o", "BatchMode=yes")
}

# ---------- 建目录 ----------
Say "创建远程目录 $RemoteDir ..."
ssh @Ssh "$User@$Server" "mkdir -p $RemoteDir" | Out-Null
if ($LASTEXITCODE -ne 0) { Bad "创建目录失败"; exit 1 }

# ---------- 传文件 ----------
Say "上传程序文件..."
foreach ($f in @("app.py", "zf.py", "push_data.py", "README.md")) {
    $p = Join-Path $ProjectRoot $f
    if (-not (Test-Path $p)) { Bad "本地缺少 $f"; exit 1 }
    scp @Ssh $p "$User@${Server}:$RemoteDir/" | Out-Null
    if ($LASTEXITCODE -ne 0) { Bad "上传 $f 失败"; exit 1 }
}
foreach ($d in @("web", "deploy")) {
    $p = Join-Path $ProjectRoot $d
    if (-not (Test-Path $p)) { Bad "本地缺少目录 $d"; exit 1 }
    scp @Ssh -r $p "$User@${Server}:$RemoteDir/" | Out-Null
    if ($LASTEXITCODE -ne 0) { Bad "上传目录 $d 失败"; exit 1 }
}
Ok "文件已上传"

# ---------- 远程安装 ----------
Say "在服务器上安装服务（systemd，开机自启）..."
ssh @Ssh "$User@$Server" "bash $RemoteDir/deploy/deploy.sh"
if ($LASTEXITCODE -ne 0) { Bad "远程部署失败，看上面的报错"; exit 1 }

# ---------- 取口令 ----------
Say "读取访问口令..."
$Token = (ssh @Ssh "$User@$Server" "cat /opt/course-table/tunnel_token.txt").Trim()
if (-not $Token) { Bad "读不到口令"; exit 1 }
Ok "口令：$Token"

# ---------- 推送课表 ----------
Say "推送你本地的课表..."
$push = Join-Path $ProjectRoot "push_data.py"
if (Test-Path $push) {
    python $push --server "http://${Server}:$AppPort" --token $Token
    if ($LASTEXITCODE -ne 0) {
        Bad "推送失败。多半是防火墙没放行 $AppPort 端口："
        Bad "  腾讯云轻量 → 实例 → 防火墙 → 添加规则 → TCP $AppPort → 0.0.0.0/0"
    }
}

Write-Host ""
Write-Host "==============================================" -ForegroundColor Yellow
Write-Host "  完成 · 手机打开：" -ForegroundColor Yellow
Write-Host "  http://${Server}:${AppPort}/?token=$Token" -ForegroundColor Green
Write-Host "==============================================" -ForegroundColor Yellow
Write-Host ""
Write-Host "  打不开先查防火墙有没有放行 $AppPort" -ForegroundColor Gray
Write-Host ""
