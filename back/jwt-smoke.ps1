param([string]$Base = 'http://127.0.0.1:8081')
# JWT 冒烟测试：验证签发格式、验签、篡改拦截、旧 UUID token 失效
$ErrorActionPreference = 'Stop'
$redisC = (& docker ps --format '{{.Names}}' 2>$null | Where-Object { $_ -match 'redis' } | Select-Object -First 1)

function Req($method, $path, $token, $body) {
    $h = @{}
    if ($token) { $h['accessToken'] = $token }
    $p = @{ Uri = "$Base$path"; Method = $method; Headers = $h; SkipHttpErrorCheck = $true; UseBasicParsing = $true }
    if ($body) { $p['ContentType'] = 'application/x-www-form-urlencoded'; $p['Body'] = $body }
    $r = Invoke-WebRequest @p
    return [pscustomobject]@{ Status = [int]$r.StatusCode; Body = [string]$r.Content }
}

function Login($u, $p) {
    $ci = (((Req 'GET' '/zwz/common/captcha/init' $null $null).Body) | ConvertFrom-Json).result
    $code = ((docker exec $redisC redis-cli -n 1 GET $ci) -join '').Trim().Trim('"')
    $r = Req 'POST' '/zwz/login' $null "username=$u&password=$p&captchaId=$ci&code=$code&saveLogin=true"
    $j = $r.Body | ConvertFrom-Json
    return [pscustomobject]@{ Ok = $j.success; Token = $j.result; Msg = $j.message }
}

function B64UrlDecode($s) {
    $s = $s.Replace('-', '+').Replace('_', '/')
    switch ($s.Length % 4) { 2 { $s += '==' } 3 { $s += '=' } }
    return [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($s))
}
function B64UrlEncode($s) {
    $b = [Text.Encoding]::UTF8.GetBytes($s)
    return [Convert]::ToBase64String($b).Replace('+', '-').Replace('/', '_').TrimEnd('=')
}

$login = Login 'user1' '123456'
if (-not $login.Ok) { Write-Output "登录失败: $($login.Msg)"; exit 1 }
$tok = $login.Token

$parts = $tok.Split('.')
Write-Output "1) token 段数 = $($parts.Count)（JWT 应为 3）"
Write-Output "2) header  = $(B64UrlDecode $parts[0])"
$payloadJson = B64UrlDecode $parts[1]
Write-Output "3) payload = $payloadJson"

$payload = $payloadJson | ConvertFrom-Json
Write-Output "4) 含 ver claim = $($null -ne $payload.ver)，sub = $($payload.sub)"

$r = Req 'GET' '/zwz/user/info' $tok $null
Write-Output "5) 正常 token 访问 /user/info -> status=$($r.Status)，success=$((($r.Body | ConvertFrom-Json).success))"

# 篡改 sub：保留原签名，改载荷里的用户名
$tamperedPayload = $payloadJson.Replace('"sub":"user1"', '"sub":"admin"')
$fake = $parts[0] + '.' + (B64UrlEncode $tamperedPayload) + '.' + $parts[2]
$r = Req 'GET' '/zwz/user/info' $fake $null
Write-Output "6) 篡改 sub 后访问 -> status=$($r.Status)，code=$((($r.Body | ConvertFrom-Json).code))，msg=$((($r.Body | ConvertFrom-Json).message))"

# 旧格式 UUID token
$r = Req 'GET' '/zwz/user/info' 'a1b2c3d4e5f60718293a4b5c6d7e8f90' $null
Write-Output "7) 旧 UUID 格式 token 访问 -> status=$($r.Status)，msg=$((($r.Body | ConvertFrom-Json).message))"

# 无 token
$r = Req 'GET' '/zwz/user/info' $null $null
Write-Output "8) 无 token 访问 -> status=$($r.Status)"
