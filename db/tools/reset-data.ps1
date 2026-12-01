# 一键重建 med_reg 库测试数据
#
# 用法（在任意目录执行）：
#   pwsh -File .\reset-data.ps1                  # 号源滚动到“今天”起 14 天
#   pwsh -File .\reset-data.ps1 -Start 2026-12-08 # 指定基准日
#
# 说明：
#   1. 在临时目录生成业务数据 SQL（幂等，可重复执行，仓库里不落文件）
#   2. 导入 med_reg 库（整体包在一个事务里，导入失败自动回滚，不会留下半套数据）
#   3. 脚本不动 a_permission / a_role / a_permission / a_dict / a_setting，登录菜单不受影响

param(
    [string]$Start = 'today',
    [string]$DbHost = '127.0.0.1',
    [int]$Port = 3306,
    [string]$Db = 'med_reg',
    [string]$DbUser = 'root',
    [string]$DbPassword = '1234567890',
    [string]$MysqlPath = ''
)

$ErrorActionPreference = 'Stop'

$toolsDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$dbDir = Split-Path -Parent $toolsDir
$sqlOut = Join-Path ([System.IO.Path]::GetTempPath()) 'med_reg_reset_business_data.sql'

if (-not $MysqlPath) {
    $MysqlPath = 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe'
    if (-not (Test-Path $MysqlPath)) {
        $cmd = Get-Command mysql.exe -ErrorAction SilentlyContinue
        if ($cmd) { $MysqlPath = $cmd.Source }
    }
}
if (-not (Test-Path $MysqlPath)) { throw "找不到 mysql.exe，请用 -MysqlPath 指定完整路径" }

# 1) 生成 SQL
Write-Output "[1/3] 生成数据脚本（基准日 $Start）..."
& python (Join-Path $toolsDir 'generate_test_data.py') `
    --hashes (Join-Path $toolsDir 'password_hashes.txt') `
    --start $Start `
    --out $sqlOut
if ($LASTEXITCODE -ne 0) { throw "生成失败，退出码 $LASTEXITCODE" }

# 2) 导入
Write-Output "[2/3] 导入 $Db 库..."
$env:MYSQL_PWD = $DbPassword
$line = '"{0}" --user={1} --host={2} --port={3} --default-character-set=utf8mb4 -D {4} < "{5}"' -f `
    $MysqlPath, $DbUser, $DbHost, $Port, $Db, $sqlOut
cmd /c $line
if ($LASTEXITCODE -ne 0) { throw "导入失败，退出码 $LASTEXITCODE（事务已回滚，库内仍是旧数据）" }

# 3) 汇总
Write-Output "[3/3] 导入完成，当前数据量："
& $MysqlPath --user=$DbUser --host=$DbHost --port=$Port --default-character-set=utf8mb4 -D $Db -e @"
SELECT '部门' t, COUNT(*) n FROM a_department
UNION ALL SELECT '临床科室', COUNT(*) FROM a_hospital_subject
UNION ALL SELECT '医生', COUNT(*) FROM a_doctor
UNION ALL SELECT '号源', COUNT(*) FROM a_doctor_scheduling
UNION ALL SELECT '挂号单', COUNT(*) FROM a_hospital_order
UNION ALL SELECT '支付流水', COUNT(*) FROM a_payment_record
UNION ALL SELECT '用户', COUNT(*) FROM a_user;
SELECT MIN(date) AS 首个号源日, MAX(date) AS 最后号源日,
       SUM(date >= CURDATE() AND order_flag = 0) AS 可约号
FROM a_doctor_scheduling;
"@
