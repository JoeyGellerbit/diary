param([Parameter(Mandatory = $true)][string]$ApkPath)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'use-local-tools.ps1')
$diaryApk = (Resolve-Path -LiteralPath $ApkPath).Path
$diaryBuildTools = Join-Path $env:ANDROID_HOME 'build-tools/35.0.0'
$diaryPermissions = & (Join-Path $diaryBuildTools 'aapt2.exe') dump permissions $diaryApk
if ($LASTEXITCODE -ne 0) { throw '无法读取 APK 权限' }
if (($diaryPermissions -join "`n") -notmatch 'android\.permission\.INTERNET') { throw 'APK 缺少手动云备份所需的 INTERNET 权限' }
$diaryMediaPermissions = @('android.permission.READ_EXTERNAL_STORAGE', 'android.permission.READ_MEDIA_IMAGES', 'android.permission.READ_MEDIA_VISUAL_USER_SELECTED')
$diaryAllowedPermissions = @('android.permission.INTERNET') + $diaryMediaPermissions
$diaryAndroidPermissions = [regex]::Matches(($diaryPermissions -join "`n"), "uses-permission: name='(android\.permission\.[^']+)'") | ForEach-Object { $_.Groups[1].Value }
foreach ($permission in $diaryAndroidPermissions) {
    if ($permission -notin $diaryAllowedPermissions) { throw "APK 含有本功能不需要的系统权限: $permission" }
}
if ($diaryAndroidPermissions.Count -gt 0) {
    foreach ($permission in $diaryMediaPermissions) {
        if ($permission -notin $diaryAndroidPermissions) { throw "APK 缺少相册兼容权限: $permission" }
    }
    if (($diaryPermissions -join "`n") -notmatch "uses-permission: name='android\.permission\.READ_EXTERNAL_STORAGE' maxSdkVersion='32'") {
        throw '旧版存储读取权限未限定到 API 32'
    }
}
$diaryManifest = & (Join-Path $diaryBuildTools 'aapt2.exe') dump xmltree $diaryApk --file AndroidManifest.xml
if ($LASTEXITCODE -ne 0) { throw '无法读取 APK 清单' }
if (($diaryManifest -join "`n") -notmatch ':allowBackup\([^\r\n]*\)=false') { throw 'APK 未禁用系统备份' }
if (($diaryManifest -join "`n") -match ':debuggable\([^\r\n]*\)=true') { throw '交付 APK 仍为调试模式' }
if (($diaryManifest -join "`n") -match 'EmojiCompatInitializer') { throw 'APK 仍配置了可下载表情字体初始化器' }
$diaryResources = & (Join-Path $diaryBuildTools 'aapt2.exe') dump resources $diaryApk
if ($LASTEXITCODE -ne 0) { throw '无法读取 APK 资源索引' }
function Get-DiaryXmlPath([string]$name) {
    $pattern = '(?m)^\s*resource \S+ xml/' + [regex]::Escape($name) + '\r?\n\s*\(\) \(file\) (\S+) type=XML'
    if (($diaryResources -join "`n") -notmatch $pattern) { throw "APK 缺少资源 $name" }
    return $Matches[1]
}
$diaryOldBackup = & (Join-Path $diaryBuildTools 'aapt2.exe') dump xmltree $diaryApk --file (Get-DiaryXmlPath 'backup_rules')
if ($LASTEXITCODE -ne 0) { throw 'APK 缺少旧版备份排除资源' }
$diaryExtraction = & (Join-Path $diaryBuildTools 'aapt2.exe') dump xmltree $diaryApk --file (Get-DiaryXmlPath 'data_extraction_rules')
if ($LASTEXITCODE -ne 0) { throw 'APK 缺少数据提取排除资源' }
if (($diaryExtraction -join "`n") -notmatch 'cloud-backup' -or ($diaryExtraction -join "`n") -notmatch 'device-transfer') { throw '备份规则不完整' }
foreach ($domain in @('root', 'file', 'database', 'sharedpref', 'external')) {
    $pattern = 'domain="' + $domain + '"'
    if ([regex]::Matches(($diaryOldBackup -join "`n"), $pattern).Count -ne 1 -or
        [regex]::Matches(($diaryExtraction -join "`n"), $pattern).Count -ne 2) { throw "备份排除域不完整: $domain" }
}
$diaryCertificate = & (Join-Path $diaryBuildTools 'apksigner.bat') verify --verbose --print-certs $diaryApk
if ($LASTEXITCODE -ne 0) { throw 'APK 签名验证失败' }
& (Join-Path $diaryBuildTools 'zipalign.exe') -c -P 16 4 $diaryApk
if ($LASTEXITCODE -ne 0) { throw 'APK ZIP 对齐验证失败' }
$diaryBadging = & (Join-Path $diaryBuildTools 'aapt2.exe') dump badging $diaryApk
if ($LASTEXITCODE -ne 0) { throw '无法读取版本信息' }
$diaryReport = [ordered]@{
    apk = $diaryApk
    sha256 = (Get-FileHash -LiteralPath $diaryApk -Algorithm SHA256).Hash
    bytes = (Get-Item -LiteralPath $diaryApk).Length
    permissions = $diaryPermissions
    package = ($diaryBadging | Select-String '^package:').Line
    sdk = ($diaryBadging | Select-String '^(sdkVersion|targetSdkVersion):').Line
    certificate = $diaryCertificate
    manifest = $diaryManifest
    oldBackupRules = $diaryOldBackup
    extractionRules = $diaryExtraction
}
New-Item -ItemType Directory -Path (Join-Path $diaryWorkspace '.local/verification') -Force | Out-Null
$diaryReport | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $diaryWorkspace '.local/verification/apk-report.json') -Encoding utf8
Write-Output "APK 签名、最小权限、备份资源和 ZIP 对齐检查通过。SHA-256: $($diaryReport.sha256)"
