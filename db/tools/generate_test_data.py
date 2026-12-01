# -*- coding: utf-8 -*-
"""
医院门诊预约挂号系统 · 测试数据集生成器

用法（输出到临时目录即可，仓库里只保留 db/med_reg.sql 一个 SQL）：
    # 默认以 2026-12-01 为基准
    python generate_test_data.py --hashes password_hashes.txt --out %TEMP%\reset_business_data.sql

    # 把号源滚动到新的 14 天（最常用）
    python generate_test_data.py --hashes password_hashes.txt --start 2026-12-08 --out %TEMP%\reset_business_data.sql

    # 不传 --start 时默认取 2026-12-01；传 today 等价于当天
    python generate_test_data.py --hashes password_hashes.txt --start today --out %TEMP%\reset_business_data.sql

设计原则：
1. 只重建业务数据；角色 / 权限 / 菜单 / 数据字典 / 系统配置保留，保证 admin 能正常登录。
2. 所有号源日期以 --start 为基准向后推 14 天，保证“预约挂号”页面始终有可约号。
3. 订单状态严格遵从代码约束：
   - status=0 正常, status=1 取消
   - 取消必然把 money_flag 归 0（HospitalOrderController#noneOrder）
   - 每张已付款订单必须有一条支付流水，退款后流水 status=1
   - 一个号源最多挂一张有效单（uk_active_slot 生成列）
"""
import argparse
import json
import random
import sys
from datetime import date, datetime, timedelta


def _early_start():
    """在模块级数据构建之前先读 --start，避免整份数据按旧日期生成。"""
    argv = sys.argv[1:]
    raw = None
    for i, a in enumerate(argv):
        if a == "--start" and i + 1 < len(argv):
            raw = argv[i + 1]
        elif a.startswith("--start="):
            raw = a.split("=", 1)[1]
    if not raw:
        return date(2026, 12, 1)
    if raw.strip().lower() == "today":
        return date.today()
    return date.fromisoformat(raw.strip())


START = _early_start()              # 数据基准日（可用 --start 覆盖）
FUTURE_DAYS = 14                    # 未来排班天数
RNG = random.Random(20261201)

DAY_ID = 1800000000000000000
SUB_ID = 1810000000000000000
DOC_ID = 1820000000000000000
SCH_ID = 1830000000000000000
ORD_ID = 1840000000000000000
PAY_ID = 1850000000000000000
MSG_ID = 1860000000000000000
NEWS_ID = 1870000000000000000
USR_ID = 1880000000000000000
PAST_SCH_ID = 1839000000000000000

ADMIN_ID = "682265633886208"
ADMIN_HASH = "$2a$10$PS04ecXfknNd3V8d.ymLTObQciapMU4xU8.GADBZZsuTZr7ymnagy"
ROLE_USER_ID = 496138616573953
ROLE_ADMIN_ID = 496138616573952


def q(value):
    """SQL 字面量"""
    if value is None:
        return "NULL"
    if isinstance(value, bool):
        return "b'1'" if value else "b'0'"
    if isinstance(value, (int, float)):
        return str(value)
    return "'" + str(value).replace("'", "''") + "'"


def dt(d, hour, minute, second=0, micro=0):
    return f"{d} {hour:02d}:{minute:02d}:{second:02d}.{micro:06d}"


def insert_sql(table, columns, rows):
    for idx, r in enumerate(rows):
        if len(r) != len(columns):
            raise ValueError(f"{table} 第 {idx + 1} 行列数不匹配：列 {len(columns)}，值 {len(r)}")
    lines = [f"INSERT INTO `{table}` ({', '.join('`' + c + '`' for c in columns)}) VALUES"]
    body = ",\n".join("    (" + ", ".join(q(v) for v in row) + ")" for row in rows)
    lines.append(body + ";")
    return "\n".join(lines)


# ---------------------------------------------------------------------------
# 1. 行政科室（组织架构，供用户管理页的部门树使用）
# ---------------------------------------------------------------------------
departments = [
    # (id, parent, title, is_top, sort)
    (1, 0, "门诊部", True, 1),
    (2, 0, "医务科", True, 2),
    (3, 0, "护理部", True, 3),
    (4, 0, "财务科", False, 4),
    (5, 0, "信息科", False, 5),
    (6, 0, "后勤保障部", False, 6),
    (7, 1, "挂号收费处", False, 1),
    (8, 1, "门诊导诊台", False, 2),
    (9, 2, "医疗质量控制组", False, 1),
    (10, 2, "病案统计室", False, 2),
    (11, 3, "门诊护理单元", False, 1),
    (12, 5, "运维值班组", False, 1),
    (13, 6, "物资供应组", False, 1),
]

# ---------------------------------------------------------------------------
# 2. 临床科室
# ---------------------------------------------------------------------------
subjects = [
    # (code, name, duty, start_date, about, remark)
    ("A01", "内科", "张建国", "2015-06-01",
     "承担常见内科疾病的初诊、复诊与慢性病长期管理，涵盖呼吸、内分泌、血液等亚专业，年门诊量约 6 万人次。",
     "下设呼吸、内分泌、血液三个专业组，开设慢病随访门诊。"),
    ("A02", "外科", "陈志强", "2016-03-15",
     "开展普外、肝胆、甲状腺、乳腺等常规手术，配备日间手术病房，平均住院日 4.2 天。",
     "日间手术占比逐年提升，疝气、胆囊手术可当天出院。"),
    ("A03", "骨科", "刘海峰", "2014-09-01",
     "以创伤骨科、关节外科、脊柱外科为特色，常规开展髋膝关节置换与椎间孔镜微创手术。",
     "骨质疏松与运动损伤是门诊主要病种。"),
    ("A04", "眼科", "孙丽娟", "2017-05-20",
     "开展白内障超声乳化、青光眼、眼底病激光与屈光不正矫治，配备 OCT 与眼底照相设备。",
     "青少年近视防控门诊每周二、四下午开放。"),
    ("A05", "口腔科", "郑雅琴", "2013-11-01",
     "提供口腔内科、修复、正畸与种植治疗，设有独立消毒供应室与种植手术室。",
     "种植牙需先做口腔 CT 与骨量评估。"),
    ("A06", "儿科", "何秀兰", "2015-04-10",
     "覆盖小儿呼吸、消化、神经与生长发育亚专业，开设儿童雾化中心与哮喘专病门诊。",
     "夜间急诊提供儿科发热绿色通道。"),
    ("A07", "妇产科", "冯春燕", "2012-07-01",
     "承担孕期保健、高危妊娠管理与妇科常见疾病诊治，开设孕妇学校与产后康复门诊。",
     "产科建档需孕 12 周前完成。"),
    ("A08", "皮肤科", "邓志远", "2018-03-01",
     "诊治湿疹、银屑病、痤疮、白癜风等常见皮肤病，开展皮肤镜检测与光疗项目。",
     "光疗需提前预约，每周一至周五下午。"),
    ("A09", "耳鼻咽喉科", "彭宏伟", "2016-10-08",
     "开展鼻内镜、支撑喉镜与耳显微手术，收治鼻窦炎、中耳炎、声带息肉等疾病。",
     "听力检测与变态反应检测需单独预约。"),
    ("A10", "消化内科", "曾繁荣", "2014-02-17",
     "以内镜诊治为特色，常规开展胃肠镜、ERCP、ESD 与消化道早癌筛查。",
     "无痛胃肠镜需家属陪同并提前完成心电图。"),
    ("A11", "心血管内科", "罗建华", "2015-08-01",
     "开设胸痛中心与心衰门诊，开展冠脉造影、支架植入、起搏器植入与心脏康复。",
     "胸痛患者请直接走急诊胸痛绿色通道。"),
    ("A12", "神经内科", "梁志明", "2016-06-06",
     "诊治脑血管病、癫痫、帕金森病与头痛眩晕，配备卒中绿色通道与静脉溶栓治疗。",
     "卒中中心 24 小时待命，发病 4.5 小时内可溶栓。"),
    ("A13", "泌尿外科", "董海涛", "2017-12-01",
     "开展泌尿系结石、前列腺增生与泌尿系肿瘤的微创治疗，配备钬激光与腹腔镜系统。",
     "结石成分分析可指导复发预防。"),
    ("A14", "康复医学科", "蒋丽萍", "2019-03-11",
     "提供运动损伤、卒中后遗症与术后功能康复训练，开设物理治疗与作业治疗门诊。",
     "康复训练需连续评估，建议固定治疗师。"),
]

# ---------------------------------------------------------------------------
# 3. 医生
# ---------------------------------------------------------------------------
MONEY = {"主任医师": 50.00, "副主任医师": 35.00, "主治医师": 25.00}
doctor_seed = [
    # (姓名, 科室代码, 职称, 学历, 专业, 毕业学校, 年龄, 工作时间, 擅长)
    ("张建国", "A01", "主任医师", "硕士研究生", "内科学", "浙江大学医学院", 54, "1996-07-01", "高血压、糖尿病等慢性病综合管理"),
    ("李慧敏", "A01", "副主任医师", "硕士研究生", "内分泌与代谢病", "温州医科大学", 45, "2005-08-01", "甲状腺疾病与血糖调控"),
    ("王振宇", "A01", "主治医师", "本科学士", "临床医学", "南京医科大学", 36, "2013-07-15", "呼吸道感染与发热待查"),
    ("陈志强", "A02", "主任医师", "博士研究生", "外科学", "上海交通大学医学院", 52, "1998-09-01", "肝胆胰疾病与腹腔镜手术"),
    ("周文杰", "A02", "主治医师", "硕士研究生", "普外科", "中山大学中山医学院", 37, "2012-07-01", "甲状腺、乳腺良性肿物切除"),
    ("刘海峰", "A03", "主任医师", "博士研究生", "骨外科学", "浙江大学医学院", 50, "2000-08-01", "髋膝关节置换与脊柱微创"),
    ("赵国庆", "A03", "副主任医师", "硕士研究生", "创伤骨科", "温州医科大学", 43, "2007-07-01", "四肢骨折与运动损伤修复"),
    ("孙丽娟", "A04", "副主任医师", "硕士研究生", "眼科学", "温州医科大学", 44, "2006-08-01", "白内障超声乳化与青光眼诊治"),
    ("吴敏", "A04", "主治医师", "本科学士", "眼视光学", "天津医科大学", 34, "2015-07-01", "青少年近视防控与验光配镜"),
    ("郑雅琴", "A05", "主任医师", "硕士研究生", "口腔医学", "四川大学华西口腔医学院", 49, "2001-07-01", "口腔种植与复杂义齿修复"),
    ("徐鹏", "A05", "主治医师", "本科学士", "口腔医学", "武汉大学口腔医学院", 35, "2014-07-01", "龋病治疗与根管治疗"),
    ("何秀兰", "A06", "副主任医师", "硕士研究生", "儿科学", "复旦大学上海医学院", 46, "2004-08-01", "儿童哮喘与反复呼吸道感染"),
    ("马晓东", "A06", "主治医师", "硕士研究生", "儿科学", "浙江大学医学院", 35, "2014-08-01", "小儿腹泻与生长发育评估"),
    ("冯春燕", "A07", "主任医师", "博士研究生", "妇产科学", "北京大学医学部", 51, "1999-08-01", "高危妊娠管理与妇科肿瘤"),
    ("唐婉", "A07", "副主任医师", "硕士研究生", "妇产科学", "华中科技大学同济医学院", 42, "2008-07-01", "孕期保健与产后康复"),
    ("邓志远", "A08", "副主任医师", "硕士研究生", "皮肤病与性病学", "安徽医科大学", 41, "2009-08-01", "银屑病、湿疹的规范化治疗"),
    ("曹静", "A08", "主治医师", "本科学士", "临床医学", "南昌大学医学院", 33, "2016-07-01", "痤疮与敏感肌护理"),
    ("彭宏伟", "A09", "主任医师", "硕士研究生", "耳鼻咽喉科学", "山东大学医学院", 53, "1997-07-01", "鼻内镜手术与慢性鼻窦炎"),
    ("宋佳", "A09", "主治医师", "硕士研究生", "耳鼻咽喉科学", "吉林大学白求恩医学部", 34, "2015-08-01", "中耳炎与听力障碍评估"),
    ("曾繁荣", "A10", "主任医师", "博士研究生", "消化内科学", "浙江大学医学院", 50, "2000-07-01", "消化道早癌内镜筛查与 ESD"),
    ("谢丽", "A10", "副主任医师", "硕士研究生", "消化内科学", "温州医科大学", 44, "2006-07-01", "慢性胃炎、炎症性肠病"),
    ("罗建华", "A11", "主任医师", "博士研究生", "心血管内科学", "首都医科大学", 52, "1998-08-01", "冠心病介入治疗与胸痛评估"),
    ("高翔", "A11", "副主任医师", "硕士研究生", "心血管内科学", "上海交通大学医学院", 43, "2007-08-01", "心律失常与起搏器随访"),
    ("苏晴", "A11", "主治医师", "硕士研究生", "心血管内科学", "浙江大学医学院", 34, "2015-07-01", "高血压与心衰长期管理"),
    ("梁志明", "A12", "主任医师", "博士研究生", "神经病学", "中山大学中山医学院", 51, "1999-07-01", "脑血管病与静脉溶栓"),
    ("韩雪", "A12", "主治医师", "硕士研究生", "神经病学", "苏州大学医学院", 35, "2014-07-01", "头痛、眩晕与睡眠障碍"),
    ("董海涛", "A13", "副主任医师", "硕士研究生", "泌尿外科学", "天津医科大学", 45, "2005-08-01", "泌尿系结石与前列腺微创手术"),
    ("余强", "A13", "主治医师", "本科学士", "临床医学", "郑州大学医学院", 36, "2013-07-01", "包皮环切与膀胱镜检查"),
    ("蒋丽萍", "A14", "副主任医师", "硕士研究生", "康复医学与理疗学", "南京医科大学", 46, "2004-07-01", "卒中后运动功能康复"),
    ("卢伟", "A14", "主治医师", "本科学士", "康复治疗学", "福建医科大学", 33, "2016-08-01", "肩颈腰腿痛与运动损伤康复"),
]

subjects_by_code = {}
subject_rows = []
for i, (code, name, duty, start_date, about, remark) in enumerate(subjects):
    sid = str(SUB_ID + i + 1)
    subjects_by_code[code] = (sid, name)
    subject_rows.append([
        sid, "admin", dt("2026-03-01", 9, 30), 0, None, None,
        about, duty, remark, start_date, code, name, "", "",
    ])

doctor_rows = []
doctors = []
for i, (name, code, level, edu, major, uni, age, work_date, skill) in enumerate(doctor_seed):
    sid, sname = subjects_by_code[code]
    did = str(DOC_ID + i + 1)
    doctors.append({
        "id": did, "name": name, "subject_id": sid, "subject_name": sname,
        "money": MONEY[level], "level": level, "index": i,
    })
    about = f"{level}，{edu}，{major}专业。{work_date[:4]} 年参加工作，长期从事{sname}临床工作，擅长{skill}。"
    doctor_rows.append([
        did, "admin", dt("2026-03-01", 10, 0), 0, None, None,
        about, age, name, edu, major, MONEY[level], "",
        level, sid, sname, uni, work_date,
    ])

# ---------------------------------------------------------------------------
# 4. 排班号源
# ---------------------------------------------------------------------------
NUMS = {"主任医师": 15, "副主任医师": 12, "主治医师": 10}
scheduling_rows = []
future_slots = []
for d in doctors:
    for day_offset in range(FUTURE_DAYS):
        day = START + timedelta(days=day_offset)
        # 每位医生固定门诊日：上午隔 3 天，下午隔 4 天，保证号源分散
        for step, mod, rem in ((0, 3, 0), (1, 4, 1)):
            if (day_offset + d["index"]) % mod != rem:
                continue
            n = NUMS[d["level"]]
            for number in range(1, n + 1):
                slot_id = str(SCH_ID + len(future_slots) + 1)
                row = [
                    slot_id, "admin", dt(START - timedelta(days=1), 18, 0, RNG.randint(0, 59)), 0, None, None,
                    day.isoformat(), d["id"], d["name"], str(number), 0, str(step),
                ]
                scheduling_rows.append(row)
                future_slots.append({
                    "id": slot_id, "doctor": d, "date": day.isoformat(),
                    "step": str(step), "number": str(number), "row": row,
                })

# 过去 7 天的历史号源（仅用于历史挂号单）
past_slots = []
for k, d in enumerate(doctors[:10]):
    for j in range(2):
        day = START - timedelta(days=7 - (k + j) % 7)
        for number in range(1, 6):
            slot_id = str(PAST_SCH_ID + len(past_slots) + 1)
            row = [
                slot_id, "admin", dt(day - timedelta(days=1), 17, 30), 0, None, None,
                day.isoformat(), d["id"], d["name"], str(number), 0, str((k + j) % 2),
            ]
            scheduling_rows.append(row)
            past_slots.append({
                "id": slot_id, "doctor": d, "date": day.isoformat(),
                "step": str((k + j) % 2), "number": str(number), "row": row,
            })

# ---------------------------------------------------------------------------
# 5. 用户
# ---------------------------------------------------------------------------
patients = [
    # (昵称, 用户名, 性别, 生日, 区县, 街道)
    ("林小满", "linxiaoman", "女", "1996-04-18", "440402", "香洲区情侣中路 88 号"),
    ("陈嘉禾", "chenjiahe", "男", "1989-11-02", "440402", "香洲区柠溪路 12 号"),
    ("黄书瑶", "huangshuyao", "女", "2001-07-25", "440403", "斗门区井岸镇中兴路 45 号"),
    ("周子墨", "zhouzimo", "男", "1978-02-09", "440402", "香洲区人民西路 301 号"),
    ("吴一诺", "wuyinuo", "女", "1993-09-14", "440404", "金湾区三灶镇金岛路 6 号"),
    ("郑安然", "zhenganran", "男", "1985-05-30", "440402", "香洲区吉大路 77 号"),
    ("王思远", "wangsiyuan", "男", "1999-12-21", "440402", "香洲区前山翠微街 19 号"),
    ("徐若溪", "xuruoxi", "女", "2010-03-08", "440403", "斗门区白蕉镇黄杨大道 22 号"),
    ("何嘉言", "hejiayan", "男", "1966-06-16", "440402", "香洲区梅华东路 5 号"),
    ("李沐辰", "limuchen", "男", "2003-10-11", "440404", "金湾区红旗镇双湖路 3 号"),
    ("张可欣", "zhangkexin", "女", "1991-01-27", "440402", "香洲区南屏镇北山街 8 号"),
    ("刘泽楷", "liuzekai", "男", "1982-08-05", "440402", "香洲区凤凰北路 106 号"),
    ("孙悦宁", "sunyueining", "女", "1997-11-19", "440403", "斗门区乾务镇沙龙路 15 号"),
    ("马文轩", "mawenxuan", "男", "1974-04-03", "440402", "香洲区吉柠路 24 号"),
]
disabled_users = [
    ("测试停用01", "test_disable_01", "男", "1990-05-05", "440402", "香洲区测试路 1 号"),
    ("测试停用02", "test_disable_02", "女", "1992-06-06", "440402", "香洲区测试路 2 号"),
]

user_rows = []
users = []
dept_id_menzhen = str(DAY_ID + 1)
# admin 保留原账号与原密码哈希，保证后台登录方式不变
user_rows.append([
    ADMIN_ID, "admin", dt("2026-03-01", 9, 46), "admin", dt("2026-11-30", 20, 15),
    '["440000","440400","440402"]', "", "系统管理员账号", "admin@hospital.example.com",
    "17857054388", "管理员", ADMIN_HASH, "男", 0, 1, "admin", 0,
    dept_id_menzhen, "香洲区人民东路 1 号", "强", "门诊部",
    dt("1985-01-08", 0, 0), "hospitalSubjectZWZ666zwzDoctorZWZ666pushOrderZWZ666guaOrderZWZ666myOrderZWZ666hospitalNews",
    0,
])
users.append({"id": ADMIN_ID, "name": "管理员", "username": "admin"})

all_test_users = patients + disabled_users
for i, (nick, uname, sex, birth, district, street) in enumerate(all_test_users):
    uid = str(USR_ID + i + 1)
    is_disabled = i >= len(patients)
    user_rows.append([
        uid, "admin", dt(START - timedelta(days=11), 10, i), None, None,
        json.dumps(["440000", "440400", district], separators=(",", ":")), "",
        "患者自助注册账号" if not is_disabled else "停用测试账号", f"{uname}@example.com",
        f"13{RNG.randint(100000000, 999999999)}", nick, f"__HASH_{i + 1}__", sex,
        -1 if is_disabled else 0, 0, uname, 0,
        dept_id_menzhen, street, RNG.choice(["弱", "中", "强"]), "门诊部",
        dt(birth, 0, 0), "", 0,
    ])
    users.append({"id": uid, "name": nick, "username": uname, "disabled": is_disabled})

user_role_rows = [
    [str(1470000000000000000 + i + 1), "admin", dt(START - timedelta(days=11), 10, i), 0, "admin",
     dt(START - timedelta(days=11), 10, i), str(ROLE_USER_ID), u["id"]]
    for i, u in enumerate(users[1:])
]
user_role_rows.append(["1464487931975700480", "admin", dt("2026-03-01", 9, 46), 0, "admin",
                       dt("2026-03-01", 9, 46), str(ROLE_ADMIN_ID), ADMIN_ID])

# ---------------------------------------------------------------------------
# 6. 挂号单 + 支付流水
# ---------------------------------------------------------------------------
rng_slots = future_slots[:]
RNG.shuffle(rng_slots)

def new_order(seq, user, slot, status, money_flag, create_d, create_h, create_m, update=None):
    oid = str(ORD_ID + seq)
    d = slot["doctor"]
    row = [
        oid, "admin", dt(create_d, create_h, create_m, RNG.randint(0, 59)), 0,
        "admin" if update else None,
        dt(update[0], update[1], update[2], RNG.randint(0, 59)) if update else None,
        slot["date"], d["id"], d["name"], d["money"], money_flag,
        slot["number"], slot["id"], status, slot["step"], user["id"], user["name"],
    ]
    return row

order_rows = []
pay_rows = []
orders = []
active_users = [u for u in users[1:] if not u["disabled"]]
seq = 0

# 6.1 未来已付款正常单 24 张
for i in range(24):
    seq += 1
    slot = rng_slots[i]
    user = active_users[i % len(active_users)]
    slot["row"][10] = 1                      # order_flag=1 已占用
    cday = START - timedelta(days=6 - (i % 6))
    order_rows.append(new_order(seq, user, slot, 0, 1, cday, 9 + (i % 9), 10 + (i % 45),
                                update=(cday, 9 + (i % 9), 40 + (i % 15))))
    orders.append((seq, "paid_active", user, slot))
    pay_rows.append([
        str(PAY_ID + seq), "admin", dt(cday, 9 + (i % 9), 40 + (i % 15)), 0, None, None,
        str(ORD_ID + seq), user["id"], user["name"], slot["doctor"]["money"], 0,
        "PAY" + str(202612010000000000 + seq), None, "挂号支付",
    ])

# 6.2 未来未付款正常单 16 张
for i in range(24, 40):
    seq += 1
    slot = rng_slots[i]
    user = active_users[i % len(active_users)]
    slot["row"][10] = 1
    cday = START - timedelta(days=RNG.randint(0, 4))
    order_rows.append(new_order(seq, user, slot, 0, 0, cday, 10 + (i % 8), 5 + (i % 50)))
    orders.append((seq, "unpaid_active", user, slot))

# 6.3 已取消单 12 张（6 张付款后取消并退款，6 张未付款直接取消）
for i in range(40, 52):
    seq += 1
    slot = rng_slots[i]
    user = active_users[i % len(active_users)]
    paid_before = (i - 40) % 2 == 0
    cday = START - timedelta(days=RNG.randint(1, 8))
    money_flag = 0                                   # 取消后必然为 0
    order_rows.append(new_order(seq, user, slot, 1, money_flag, cday, 8 + (i % 6), 12 + (i % 40),
                                update=(cday, 8 + (i % 6), 55 + (i % 4))))
    orders.append((seq, "cancelled_paid" if paid_before else "cancelled_unpaid", user, slot))
    if paid_before:
        pay_rows.append([
            str(PAY_ID + seq), "admin", dt(cday, 8 + (i % 6), 20), 0, "admin", dt(cday, 8 + (i % 6), 56),
            str(ORD_ID + seq), user["id"], user["name"], slot["doctor"]["money"], 1,
            "PAY" + str(202612010000000000 + seq), "REF" + str(202612010000000000 + seq), "取消挂号退款",
        ])

# 6.4 历史单 8 张（过去日期，均已付款）
for i in range(8):
    seq += 1
    slot = past_slots[i]
    user = active_users[(i + 3) % len(active_users)]
    slot["row"][10] = 1
    cday = date.fromisoformat(slot["date"]) - timedelta(days=1)
    order_rows.append(new_order(seq, user, slot, 0, 1, cday, 15 + (i % 4), 8 + (i % 40),
                                update=(cday, 15 + (i % 4), 30 + (i % 20))))
    orders.append((seq, "paid_history", user, slot))
    pay_rows.append([
        str(PAY_ID + seq), "admin", dt(cday, 15 + (i % 4), 30 + (i % 20)), 0, None, None,
        str(ORD_ID + seq), user["id"], user["name"], slot["doctor"]["money"], 0,
        "PAY" + str(202612010000000000 + seq), None, "挂号支付",
    ])

# ---------------------------------------------------------------------------
# 7. 留言板
# ---------------------------------------------------------------------------
message_rows = []
msgs = [
    ("林小满", "请问周末眼科有门诊吗？", "周六上午有眼科普通门诊，可在“预约挂号”里选择医生和号源。"),
    ("陈嘉禾", "挂号后能改就诊时间吗？", "可以在“我的挂号”里取消后重新预约，取消不收取手续费。"),
    ("黄书瑶", "儿科晚上有急诊吗？", "儿科 24 小时急诊，位于门诊楼一层东侧。"),
    ("周子墨", "支付时提示已支付怎么办？", "系统按挂号单校验，一笔单只会生成一条支付流水，可在“我的挂号”核对支付状态。"),
    ("吴一诺", "口腔科种植牙大概多少钱？", "种植费用与材料和骨条件相关，建议先挂口腔科门诊做口腔 CT 评估。"),
    ("郑安然", "体检报告多久能取？", "常规体检 3 个工作日，可在自助机或公众号查询。"),
    ("王思远", "医院停车方便吗？", "院内车位有限，建议乘坐公共交通，地铁 2 号线人民医院站下车。"),
    ("徐若溪", "能给家人代挂号吗？", "可以，预约挂号时按就诊人信息填写即可。"),
]
for i, (u, ask, reply) in enumerate(msgs):
    uid = next(x["id"] for x in users if x["name"] == u)
    mid = str(MSG_ID + i * 2 + 1)
    rid = str(MSG_ID + i * 2 + 2)
    mday = START - timedelta(days=(i % 5) + 1)
    message_rows.append([mid, u, dt(mday, 9 + (i % 6), 10 + i), 0, None, None,
                         ask, f"{mday.isoformat()} {9 + (i % 6):02d}:{10 + i:02d}:00", "",
                         uid, u])
    message_rows.append([rid, "admin", dt(mday, 14 + (i % 4), 20 + i), 0, "admin",
                         dt(mday, 14 + (i % 4), 20 + i), reply,
                         f"{mday.isoformat()} {14 + (i % 4):02d}:{20 + i:02d}:00", mid,
                         ADMIN_ID, "管理员"])

# ---------------------------------------------------------------------------
# 8. 医院新闻
# ---------------------------------------------------------------------------
news_rows = []
news = [
    ("医院门诊预约挂号系统升级公告", "预约挂号、我的挂号与在线支付模块完成升级，支持当日号源实时释放。", True, 500),
    ("2026 年冬季流感疫苗接种安排", "预防接种门诊每周一至周六上午开放流感疫苗接种，60 岁以上老人免费。", True, 400),
    ("心血管内科新增专家门诊", "自 12 月起每周三下午增设心血管内科专家门诊，限号 20 个。", False, 300),
    ("医院开展“互联网 + 护理”上门服务", "出院患者可在线申请换药、导管维护等上门护理服务。", False, 300),
    ("骨科完成一例高龄髋部骨折微创手术", "92 岁患者术后第三天即可下床活动，平均住院日缩短至 5 天。", False, 250),
    ("门诊自助机升级支持医保电子凭证", "一层至三层自助机全部支持扫码建档、挂号与缴费。", False, 250),
    ("检验科生化项目报告时间调整", "常规生化项目出报告时间调整为采样后 2 小时。", False, 200),
    ("医院举办患者安全月系列活动", "活动包含用药安全宣讲、跌倒预防演练与满意度座谈。", False, 200),
    ("康复医学科开设运动损伤康复专病门诊", "面向跑步、球类爱好者提供评估与康复训练方案。", False, 180),
    ("元旦假期门诊安排通知", "元旦当天开放假日门诊，急诊 24 小时接诊。", False, 150),
]
for i, (title, desc, top, sort) in enumerate(news):
    nid = str(NEWS_ID + i + 1)
    nday = START - timedelta(days=i * 2 + 1)
    news_rows.append([
        nid, "admin", dt(nday, 16, 30), 0, "admin", dt(nday, 16, 35),
        "yes", "yes" if top else "no", sort, desc, title,
        f"{nday.isoformat()} 00:00:00 - 2026-12-31 00:00:00", "", "", "",
    ])

# ---------------------------------------------------------------------------
# 9. 输出 SQL
# ---------------------------------------------------------------------------
def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--hashes", required=True, help="bcrypt 哈希文件，每行一个")
    ap.add_argument("--out", required=True)
    ap.add_argument("--start", default=None, help="数据基准日 YYYY-MM-DD 或 today，默认 2026-12-01")
    args = ap.parse_args()

    hashes = [x.strip() for x in open(args.hashes, encoding="utf-8") if x.strip()]
    assert len(hashes) >= len(all_test_users), "哈希数量不足"

    for i, row in enumerate(user_rows):
        if row[11].startswith("__HASH_"):
            idx = int(row[11].strip("_").replace("HASH_", ""))
            row[11] = hashes[idx % len(hashes)]

    out = []
    out.append("-- ===========================================================================")
    out.append("-- 医院门诊预约挂号系统 · 业务数据全量重建（测试 / 研读用）")
    out.append("-- 生成时间：2026-12-01    生成脚本：db/tools/generate_test_data.py")
    out.append("--")
    out.append("-- 保留不动：a_permission / a_role / a_role_permission / a_dict / a_dict_data / a_setting")
    out.append("-- 全量重建：科室、临床科室、医生、排班号源、挂号单、支付流水、留言板、新闻、用户")
    out.append("-- 清空重置：日志、文件记录、部门负责人表")
    out.append("--")
    out.append("-- 测试账号：patient 系列统一密码 123456，admin 密码保持 123456 不变")
    out.append("-- ===========================================================================")
    out.append("SET NAMES utf8mb4;")
    out.append("SET FOREIGN_KEY_CHECKS = 0;")
    out.append("")
    out.append("START TRANSACTION;")
    out.append("")
    for table in ("a_payment_record", "a_hospital_order", "a_doctor_scheduling", "a_doctor",
                  "a_hospital_subject", "a_message_board", "a_hospital_news", "a_file",
                  "a_log", "a_user_role", "a_user", "a_department",
                  "a_department_header"):
        out.append(f"DELETE FROM `{table}`;")
    out.append("")

    # 部门
    out.append("-- 行政科室")
    out.append(insert_sql("a_department",
                          ["id", "create_by", "create_time", "del_flag", "update_by", "update_time",
                           "parent_id", "sort_order", "status", "title", "is_parent"],
                          [[str(DAY_ID + d[0]), "admin", dt("2026-03-01", 9, 46), 0, None, None,
                            "0" if d[1] == 0 else str(DAY_ID + d[1]), float(d[4]), 0, d[2], d[3]]
                           for d in departments]))
    out.append("")

    out.append("-- 临床科室")
    out.append(insert_sql("a_hospital_subject",
                          ["id", "create_by", "create_time", "del_flag", "update_by", "update_time",
                           "about", "duty_doctor", "remark", "start_date", "sub_code", "sub_name",
                           "sub_number", "super_number"], subject_rows))
    out.append("")

    out.append("-- 医生")
    out.append(insert_sql("a_doctor",
                          ["id", "create_by", "create_time", "del_flag", "update_by", "update_time",
                           "about", "age", "doctor_name", "education", "major", "order_money",
                           "photo", "post_level", "subject_id", "subject_name", "university",
                           "work_date"], doctor_rows))
    out.append("")

    out.append("-- 排班号源（未来 14 天 + 过去 7 天历史号）")
    out.append(insert_sql("a_doctor_scheduling",
                          ["id", "create_by", "create_time", "del_flag", "update_by", "update_time",
                           "date", "doctor_id", "doctor_name", "number", "order_flag", "step"],
                          scheduling_rows))
    out.append("")

    out.append("-- 挂号单")
    out.append(insert_sql("a_hospital_order",
                          ["id", "create_by", "create_time", "del_flag", "update_by", "update_time",
                           "date_time", "doctor_id", "doctor_name", "money_data", "money_flag",
                           "number", "order_id", "status", "step", "user_id", "user_name"],
                          order_rows))
    out.append("")

    out.append("-- 支付流水")
    out.append(insert_sql("a_payment_record",
                          ["id", "create_by", "create_time", "del_flag", "update_by", "update_time",
                           "order_id", "user_id", "user_name", "amount", "status", "pay_no",
                           "refund_no", "remark"], pay_rows))
    out.append("")

    out.append("-- 留言板")
    out.append(insert_sql("a_message_board",
                          ["id", "create_by", "create_time", "del_flag", "update_by", "update_time",
                           "content", "date", "reply_id", "user_id", "user_name"], message_rows))
    out.append("")

    out.append("-- 医院新闻")
    out.append(insert_sql("a_hospital_news",
                          ["id", "create_by", "create_time", "del_flag", "update_by", "update_time",
                           "is_public", "is_top", "n_sort", "new_describe", "new_title",
                           "period_time", "photo", "relate_service_id", "relate_service_name"],
                          news_rows))
    out.append("")

    out.append("-- 用户（admin + 14 名患者 + 2 名停用测试账号）")
    out.append(insert_sql("a_user",
                          ["id", "create_by", "create_time", "update_by", "update_time", "address",
                           "avatar", "description", "email", "mobile", "nickname", "password",
                           "sex", "status", "type", "username", "del_flag", "department_id",
                           "street", "pass_strength", "department_title", "birth", "my_door",
                           "token_version"], user_rows))
    out.append("")

    out.append("-- 用户角色")
    out.append(insert_sql("a_user_role",
                          ["id", "create_by", "create_time", "del_flag", "update_by", "update_time",
                           "role_id", "user_id"], user_role_rows))
    out.append("")
    out.append("COMMIT;")
    out.append("SET FOREIGN_KEY_CHECKS = 1;")

    with open(args.out, "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(out))

    print(json.dumps({
        "start": START.isoformat(),
        "end": (START + timedelta(days=FUTURE_DAYS - 1)).isoformat(),
        "departments": len(departments),
        "subjects": len(subject_rows),
        "doctors": len(doctor_rows),
        "schedulings": len(scheduling_rows),
        "future_slots": len(future_slots),
        "orders": len(order_rows),
        "payment_records": len(pay_rows),
        "messages": len(message_rows),
        "news": len(news_rows),
        "users": len(user_rows),
        "user_roles": len(user_role_rows),
    }, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
