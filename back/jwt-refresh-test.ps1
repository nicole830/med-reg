param([string]$Base = 'http://127.0.0.1:8081')
# refresh token 专项验证（对应方案 JWT-1~JWT-10 中可在后端验证的部分）
$ErrorActionPreference = 'Stop'
$redisC = (& docker ps --format '{{.Names}}' 2>$null | Where-Object { $_ -match 'redis' } | Select-Object -First 1)

$script:rows = @()
function Check($id, $desc, $cond, $detail) {
    $mark = if ($cond) { 'PASS' } else { 'FAIL' }
    $script:rows += [pscustomobject]@{ Id = $id; Result = $mark; Desc = $desc; Detail = $detail }
    Write-Output ("[{0}] {1} {2} :: {3}" -f $mark, $id, $desc, $detail)
}
function Req($method, $path, $token, $body) {
    $h = @{}
    if ($token) { $h['accessToken'] = $token }
    $p = @{ Uri = "$Base$path"; Method = $method; Headers = $h; SkipHttpErrorCheck = $true; UseBasicParsing = $true }
    if ($body) { $p['ContentType'] = 'application/x-www-form-urlencoded'; $p['Body'] = $body }
    $r = Invoke-WebRequest @p
    return [pscustomobject]@{ Status = [int]$r.StatusCode; Body = [string]$r.Content; Raw = $r }
}
function Login($u, $p) {
    $ci = (((Req 'GET' '/zwz/common/captcha/init' $null $null).Body) | ConvertFrom-Json).result
    $code = ((docker exec $redisC redis-cli -n 1 GET $ci) -join '').Trim().Trim('"')
    $r = Req 'POST' '/zwz/login' $null "username=$u&password=$p&captchaId=$ci&code=$code&saveLogin=true"
    $j = $r.Body | ConvertFrom-Json
    return [pscustomobject]@{ Ok = $j.success; Access = $j.result.accessToken; Refresh = $j.result.refreshToken; ExpiresIn = $j.result.expiresIn; SetCookie = ($r.Raw.Headers['Set-Cookie'] -join ';') }
}
function Refresh($rf) {
    $r = Req 'POST' '/zwz/token/refresh' $null $null
    # 用 header 传 refresh，模拟移动端/脚本；浏览器走 cookie
    $h = @{ refreshToken = $rf }
    $p = @{ Uri = "$Base/zwz/token/refresh"; Method = 'POST'; Headers = $h; SkipHttpErrorCheck = $true; UseBasicParsing = $true }
    $resp = Invoke-WebRequest @p
    $j = [string]$resp.Content | ConvertFrom-Json
    return [pscustomobject]@{ Ok = $j.success; Code = $j.code; Msg = $j.message; Access = $j.result.accessToken; Refresh = $j.result.refreshToken }
}

$login = Login 'user1' '123456'
Check 'JWT-R1' '登录返回 accessToken/refreshToken/expiresIn' ($login.Ok -and $login.Access -and $login.Refresh -and $login.ExpiresIn -gt 0) "expiresIn=$($login.ExpiresIn)"
Check 'JWT-R2' '登录响应设置 httpOnly refresh cookie' ($login.SetCookie -match 'ZWZ_REFRESH=' -and $login.SetCookie -match 'HttpOnly') ("cookie=" + ($login.SetCookie -replace '\s+', ' '))

$acc = Req 'GET' '/zwz/user/info' $login.Access $null
Check 'JWT-R3' '登录拿到的 access 可用' ((($acc.Body | ConvertFrom-Json).success) -eq $true) ""

$f1 = Refresh $login.Refresh
Check 'JWT-R4' 'refresh 可换新 access' ($f1.Ok -and $f1.Access) "msg=$($f1.Msg)"
$newAcc = Req 'GET' '/zwz/user/info' $f1.Access $null
Check 'JWT-R5' '新 access 可用' ((($newAcc.Body | ConvertFrom-Json).success) -eq $true) ""

$f2 = Refresh $login.Refresh
Check 'JWT-R6' '10 秒宽限内旧 refresh 复用返回同一新 token' ($f2.Ok -and $f2.Refresh -eq $f1.Refresh) "same=$($f2.Refresh -eq $f1.Refresh)"

Start-Sleep -Seconds 11
$f3 = Refresh $login.Refresh
Check 'JWT-R7' '超出宽限后旧 refresh 再用被拒(防重放)' ((-not $f3.Ok) -and $f3.Code -eq 401) "msg=$($f3.Msg)"

$f4 = Refresh ('deadbeef' + 'x' * 10)
Check 'JWT-R8' '伪造 refresh 被拒' ((-not $f4.Ok) -and $f4.Code -eq 401) "msg=$($f4.Msg)"

$lg2 = Login 'user1' '123456'
$out = Req 'POST' '/zwz/token/logout' $null $null
$h = @{ refreshToken = $lg2.Refresh }
$p = @{ Uri = "$Base/zwz/token/logout"; Method = 'POST'; Headers = $h; SkipHttpErrorCheck = $true; UseBasicParsing = $true }
$resp = Invoke-WebRequest @p
$logoutOk = ([string]$resp.Content | ConvertFrom-Json).success
$f5 = Refresh $lg2.Refresh
Check 'JWT-R9' '登出后 refresh 立即失效' ($logoutOk -and (-not $f5.Ok) -and $f5.Code -eq 401) "logout=$logoutOk msg=$($f5.Msg)"

$after = Login 'user1' '123456'
Check 'JWT-R10' '登出后重新登录正常' ($after.Ok -and $after.Refresh) ""

$fails = ($script:rows | Where-Object { $_.Result -eq 'FAIL' }).Count
Write-Output ""
Write-Output ("---- 汇总: 共 {0} 项, PASS {1}, FAIL {2} ----" -f $script:rows.Count, ($script:rows.Count - $fails), $fails)
$script:rows | Format-Table -AutoSize
