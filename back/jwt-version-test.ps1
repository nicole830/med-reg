param([string]$Base = 'http://127.0.0.1:8081')
# 验证 token_version 机制：版本号 +1（并失效缓存）后，旧 JWT 立即 401
$ErrorActionPreference = 'Stop'
$mysql = 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe'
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
    $j = (Req 'POST' '/zwz/login' $null "username=$u&password=$p&captchaId=$ci&code=$code&saveLogin=true").Body | ConvertFrom-Json
    return [pscustomobject]@{ Ok = $j.success; Token = $j.result }
}
function SqlRun($q) { & $mysql -uroot -p1234567890 -D med_reg -e $q 2>$null | Out-Null }
function Evict($u) { docker exec $redisC redis-cli -n 1 DEL "user::detail:$u" 2>$null | Out-Null }

$tok = (Login 'user1' '123456').Token
$before = Req 'GET' '/zwz/user/info' $tok $null
Write-Output "A) 版本号=0 时旧 token -> status=$($before.Status), success=$((($before.Body | ConvertFrom-Json).success))"

# 模拟改密：版本号 +1 并失效缓存（真实代码由 invalidateUserToken + afterCommit 完成）
SqlRun "UPDATE a_user SET token_version = token_version + 1 WHERE username='user1';"
Evict 'user1'

$after = Req 'GET' '/zwz/user/info' $tok $null
$j = $after.Body | ConvertFrom-Json
Write-Output "B) 版本号+1 后同一 token -> status=$($after.Status), code=$($j.code), msg=$($j.message)"

$ver = (docker exec $redisC redis-cli -n 1 KEYS 'user::detail:user1' 2>$null) -join ''

# 还原：版本号回到 0，清缓存，保证后续回归可正常登录
SqlRun "UPDATE a_user SET token_version = 0 WHERE username='user1';"
Evict 'user1'
$again = Login 'user1' '123456'
Write-Output "C) 还原后重新登录 -> ok=$($again.Ok)"
$check = Req 'GET' '/zwz/user/info' $again.Token $null
Write-Output "D) 新 token 访问 -> success=$((($check.Body | ConvertFrom-Json).success))"
$tv = (& $mysql -uroot -p1234567890 -D med_reg -N -e "SELECT token_version FROM a_user WHERE username='user1';" 2>$null) -join ''
Write-Output "E) 还原后 user1.token_version = $tv"
