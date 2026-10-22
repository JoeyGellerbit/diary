$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'use-local-tools.ps1')
$diarySigningDirectory = Join-Path $diaryWorkspace '.local/signing'
$diaryKeyFile = Join-Path $diarySigningDirectory 'diary-release.p12'
$diarySigningProperties = Join-Path $diarySigningDirectory 'release.properties'
if ((Test-Path -LiteralPath $diaryKeyFile) -or (Test-Path -LiteralPath $diarySigningProperties)) {
    throw '签名文件已经存在，请保留并沿用现有密钥。'
}
New-Item -ItemType Directory -Path $diarySigningDirectory -Force | Out-Null
$diarySecretBytes = New-Object byte[] 32
$diaryRandom = [Security.Cryptography.RandomNumberGenerator]::Create()
$diaryRandom.GetBytes($diarySecretBytes)
$diaryRandom.Dispose()
$env:DIARY_RELEASE_PASSWORD = [Convert]::ToBase64String($diarySecretBytes)
try {
    & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -noprompt -alias diary -keyalg RSA -keysize 3072 -validity 10000 -storetype PKCS12 -keystore $diaryKeyFile -storepass:env DIARY_RELEASE_PASSWORD -keypass:env DIARY_RELEASE_PASSWORD -dname 'CN=Local Diary, O=Personal Offline App'
    if ($LASTEXITCODE -ne 0) { throw '签名密钥生成失败，未写入签名配置。' }
    [IO.File]::WriteAllLines($diarySigningProperties, @(
        'storeFile=.local/signing/diary-release.p12',
        'keyAlias=diary',
        "storePassword=$env:DIARY_RELEASE_PASSWORD",
        "keyPassword=$env:DIARY_RELEASE_PASSWORD"
    ), [Text.Encoding]::ASCII)
    Write-Output '已创建本机 release 签名；私钥和密码位于被 Git 忽略的 .local/signing。'
} finally {
    Remove-Item Env:\DIARY_RELEASE_PASSWORD -ErrorAction SilentlyContinue
}
