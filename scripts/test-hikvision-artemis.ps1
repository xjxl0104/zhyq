<#
.SYNOPSIS
    海康 iSecure Center (Artemis OpenAPI) 实测验证脚本（方案 A）
.EXAMPLE
    .\test-hikvision-artemis.ps1 -BaseUrl "https://hik.dipark.tech" -AppKey "你的AppKey" -AppSecret "你的AppSecret"
    .\test-hikvision-artemis.ps1 -BaseUrl "https://192.168.20.2" -AppKey "你的AppKey" -AppSecret "你的AppSecret" -InsecureSsl
#>
param(
    [Parameter(Mandatory = $true)]
    [string]$AppKey,

    [Parameter(Mandatory = $true)]
    [string]$AppSecret,

    [string]$BaseUrl = "https://hik.dipark.tech",

    [ValidateSet("wss", "hls", "ws", "rtsp")]
    [string]$Protocol = "wss",

    [switch]$InsecureSsl
)

$ErrorActionPreference = "Stop"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
if ($InsecureSsl) {
    [System.Net.ServicePointManager]::ServerCertificateValidationCallback = { $true }
}

function Invoke-HikArtemis {
    param(
        [string]$SubPath,
        [hashtable]$Body = @{}
    )
    $apiPath = if ($SubPath.StartsWith("/artemis")) { $SubPath } else { "/artemis$SubPath" }
    $cleanBase = $BaseUrl.TrimEnd("/")
    if ($cleanBase.EndsWith("/artemis")) {
        $cleanBase = $cleanBase.Substring(0, $cleanBase.Length - 8)
    }
    $url = "$cleanBase$apiPath"

    $accept = "*/*"
    $contentType = "application/json"
    $nonce = [guid]::NewGuid().ToString()
    $ts = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds().ToString()

    $stringToSign = "POST`n$accept`n$contentType`nx-ca-key:$AppKey`nx-ca-nonce:$nonce`nx-ca-timestamp:$ts`n$apiPath"
    $hmac = New-Object System.Security.Cryptography.HMACSHA256
    $hmac.Key = [System.Text.Encoding]::UTF8.GetBytes($AppSecret)
    $sig = [Convert]::ToBase64String($hmac.ComputeHash([System.Text.Encoding]::UTF8.GetBytes($stringToSign)))

    $headers = @{
        "Accept"                 = $accept
        "x-ca-key"               = $AppKey
        "x-ca-nonce"             = $nonce
        "x-ca-timestamp"         = $ts
        "x-ca-signature-headers" = "x-ca-key,x-ca-nonce,x-ca-timestamp"
        "x-ca-signature"         = $sig
    }
    $jsonBody = ($Body | ConvertTo-Json -Depth 5 -Compress)
    $resp = Invoke-RestMethod -Method Post -Uri $url -Headers $headers -ContentType $contentType -Body ([System.Text.Encoding]::UTF8.GetBytes($jsonBody)) -TimeoutSec 10
    return $resp
}

Write-Host "1) 测试根区域 (/api/resource/v1/regions/root)..." -ForegroundColor Cyan
$root = Invoke-HikArtemis -SubPath "/api/resource/v1/regions/root" -Body @{}
Write-Host "   code=$($root.code) msg=$($root.msg) rootName=$($root.data.name) indexCode=$($root.data.indexCode)"

Write-Host "2) 测试拉取前 5 路摄像头 (/api/resource/v2/camera/search)..." -ForegroundColor Cyan
$cams = Invoke-HikArtemis -SubPath "/api/resource/v2/camera/search" -Body @{ pageNo = 1; pageSize = 5 }
Write-Host "   code=$($cams.code) total=$($cams.data.total)"
$firstCam = $null
foreach ($c in $cams.data.list) {
    $code = if ($c.indexCode) { $c.indexCode } else { $c.cameraIndexCode }
    $name = if ($c.name) { $c.name } else { $c.cameraName }
    if (-not $firstCam) { $firstCam = $code }
    Write-Host "   - $name | $code | $($c.regionPathName)"
}

if ($firstCam) {
    Write-Host "3) 测试按需获取预览流 URL (protocol=$Protocol, camera=$firstCam)..." -ForegroundColor Cyan
    $preview = Invoke-HikArtemis -SubPath "/api/video/v2/cameras/previewURLs" -Body @{
        cameraIndexCode = $firstCam
        streamType      = 1
        protocol        = $Protocol
        transmode       = 1
        expand          = "transcode=0"
    }
    Write-Host "   code=$($preview.code) msg=$($preview.msg)"
    Write-Host "   URL: $($preview.data.url)" -ForegroundColor Green
}
