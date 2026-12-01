# UI 验收取证小工具（配合 7.7 手工场景使用）
# 用法示例：
#   pwsh -File .\ui-check.ps1 -Action login -User user1 -Pass 123456
#   pwsh -File .\ui-check.ps1 -Action version -User user1
#   pwsh -File .\ui-check.ps1 -Action api -Token <token> -Path /zwz/user/getUserInfo
param(
    [Parameter(Mandatory = $true)][ValidateSet('login', 'version', 'api', 'sql')] [string] $Action,
    [string] $User,
    [string] $Pass,
    [string] $Token,
    [string] $Path,
    [string] $Query,
    [string] $Method = 'GET'
)

$ErrorActionPreference = 'Stop'
$Base = 'http://127.0.0.1:8081'
$Mysql = 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe'
$Redis = 'redis-hospital'

function DoSql([string] $q) {
    $raw = & $Mysql -uroot -p1234567890 -D med_reg -N -B -e $q 2>$null
    return (($raw | Out-String).Trim() -split "`r?`n")[-1]
}

if ($Action -eq 'login') {
    $ci = ((Invoke-RestMethod -Uri "$Base/zwz/common/captcha/init" -Method Get) ).result
    $code = ((docker exec $Redis redis-cli -n 1 GET $ci) -join '').Trim().Trim('"')
    $resp = Invoke-WebRequest -Uri "$Base/zwz/login" -Method Post -SkipHttpErrorCheck -UseBasicParsing `
        -ContentType 'application/x-www-form-urlencoded' `
        -Body "username=$User&password=$Pass&captchaId=$ci&code=$code&saveLogin=true"
    $j = ($resp.Content | ConvertFrom-Json)
    $setCookie = [string]$resp.Headers['Set-Cookie']
    [pscustomobject]@{
        ok          = $j.success
        message     = $j.message
        accessToken = $(if ($j.result -is [string]) { $j.result } else { $j.result.accessToken })
        refresh     = $(if ($j.result -is [string]) { $null } else { $j.result.refreshToken })
        expiresIn   = $(if ($j.result -is [string]) { $null } else { $j.result.expiresIn })
        tokenLength = $(($(if ($j.result -is [string]) { $j.result } else { $j.result.accessToken })).Length)
        setCookie   = $setCookie
        tokenVersion = $(DoSql "SELECT token_version FROM a_user WHERE username='$User';")
    } | ConvertTo-Json -Depth 4
    exit 0
}

if ($Action -eq 'version') {
    [pscustomobject]@{ user = $User; tokenVersion = $(DoSql "SELECT token_version FROM a_user WHERE username='$User';") } | ConvertTo-Json
    exit 0
}

if ($Action -eq 'api') {
    $r = Invoke-WebRequest -Uri "$Base$Path" -Method $Method -Headers @{ accessToken = $Token } -SkipHttpErrorCheck -UseBasicParsing
    [pscustomobject]@{ status = [int]$r.StatusCode; body = ([string]$r.Content) } | ConvertTo-Json
    exit 0
}

if ($Action -eq 'sql') {
    Write-Output (DoSql $Query)
    exit 0
}
