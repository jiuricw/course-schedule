param(
    [Parameter(Mandatory = $true)][string]$Path,
    [string]$Lang = 'zh-Hans-CN',
    [string]$OutFile = ''
)

# 用 Windows 内置 OCR（无需联网、无需第三方包）识别图片，输出逐行 JSON。
# 必须在 Windows PowerShell 5.1 下运行：pwsh 7 的 WinRT 异步投影不可靠。
#
# 指定 -OutFile 时把 JSON 写成 UTF-8 无 BOM 文件。
# 强烈建议用这个方式：PS 5.1 的标准输出按控制台代码页编码（中文系统是 GBK），
# 父进程按 UTF-8 读就会拿到乱码。

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Runtime.WindowsRuntime | Out-Null

$asTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
        $_.Name -eq 'AsTask' -and
        $_.GetParameters().Count -eq 1 -and
        $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
    })[0]

function Await($WinRtTask, $ResultType) {
    $asTask = $asTaskGeneric.MakeGenericMethod($ResultType)
    $netTask = $asTask.Invoke($null, @($WinRtTask))
    $netTask.Wait(-1) | Out-Null
    $netTask.Result
}

[Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime] | Out-Null
[Windows.Graphics.Imaging.BitmapDecoder, Windows.Graphics.Imaging, ContentType = WindowsRuntime] | Out-Null
[Windows.Media.Ocr.OcrEngine, Windows.Media.Ocr, ContentType = WindowsRuntime] | Out-Null
[Windows.Globalization.Language, Windows.Globalization, ContentType = WindowsRuntime] | Out-Null

$file = Await ([Windows.Storage.StorageFile]::GetFileFromPathAsync($Path)) ([Windows.Storage.StorageFile])
$stream = Await ($file.OpenAsync([Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream])
$decoder = Await ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($stream)) ([Windows.Graphics.Imaging.BitmapDecoder])
$bitmap = Await ($decoder.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap])

$language = [Windows.Globalization.Language]::new($Lang)
$engine = [Windows.Media.Ocr.OcrEngine]::TryCreateFromLanguage($language)
if ($null -eq $engine) {
    Write-Error "OCR 引擎无法创建：$Lang"
    exit 2
}

$result = Await ($engine.RecognizeAsync($bitmap)) ([Windows.Media.Ocr.OcrResult])

$lines = @()
foreach ($line in $result.Lines) {
    $words = @()
    foreach ($w in $line.Words) {
        $words += [pscustomobject]@{
            t = $w.Text
            x = [int]$w.BoundingRect.X
            y = [int]$w.BoundingRect.Y
            w = [int]$w.BoundingRect.Width
            h = [int]$w.BoundingRect.Height
        }
    }
    $lines += [pscustomobject]@{ text = $line.Text; words = $words }
}

$json = [pscustomobject]@{
    width  = [int]$decoder.PixelWidth
    height = [int]$decoder.PixelHeight
    count  = $lines.Count
    lines  = $lines
} | ConvertTo-Json -Depth 6 -Compress

# 输出方式：
#   默认  → stdout 打印 "B64:" + Base64(UTF-8 JSON)
#           Base64 是纯 ASCII，不受中文系统控制台代码页(GBK)影响，
#           父进程解码后一定是正确的中文。
#   指定 -OutFile 时额外再写一份 UTF-8 文件（可选，主用 B64）。
$utf8 = [System.Text.Encoding]::UTF8
$b64 = [Convert]::ToBase64String($utf8.GetBytes($json))
Write-Output ("B64:" + $b64)

if ($OutFile) {
    try {
        [System.IO.File]::WriteAllText($OutFile, $json, $utf8)
    }
    catch {
        # 文件写不进去不影响主通道
    }
}
