<template>
<div class="search">
    <Card>
        <Row>
            <Form ref="searchForm" :model="searchForm" inline :label-width="0" @keydown.enter.native="handleSearch">
                <Form-item label="" prop="dateTime">
                    <DatePicker type="date" placeholder="就诊日期" v-model="dateValue" @on-change="changeDate" clearable style="width: 160px"></DatePicker>
                </Form-item>
                <Form-item label="" prop="doctorName">
                    <Input type="text" v-model="searchForm.doctorName" placeholder="医生姓名" clearable style="width: 150px" />
                </Form-item>
                <Form-item label="" prop="userName">
                    <Input type="text" v-model="searchForm.userName" placeholder="患者姓名" clearable style="width: 150px" />
                </Form-item>
                <Form-item label="" prop="status">
                    <Select v-model="searchForm.status" placeholder="挂号状态" clearable style="width: 130px">
                        <Option :value="0">正常</Option>
                        <Option :value="1">已取消</Option>
                    </Select>
                </Form-item>
                <Form-item label="" prop="moneyFlag">
                    <Select v-model="searchForm.moneyFlag" placeholder="支付情况" clearable style="width: 130px">
                        <Option :value="0">未支付</Option>
                        <Option :value="1">已支付</Option>
                    </Select>
                </Form-item>
                <Form-item style="margin-left:10px;">
                    <Button @click="handleSearch" type="primary" icon="ios-search" size="small" ghost>搜索</Button>
                    <Button @click="handleReset" type="warning" icon="md-refresh" size="small" ghost style="margin-left:8px;">重置</Button>
                </Form-item>
            </Form>
        </Row>
        <Row>
            <Table :loading="loading" border stripe size="small" :columns="columns" :data="data"></Table>
        </Row>
        <Row type="flex" justify="end" class="page">
            <Page :current="searchForm.pageNumber" :total="total" :page-size="searchForm.pageSize"
                  @on-change="changePage" @on-page-size-change="changePageSize"
                  :page-size-opts="[15,20,50]" size="small" show-total show-elevator show-sizer></Page>
        </Row>
    </Card>
</div>
</template>

<script>
import { getOrderPage } from "./api.js";

export default {
    name: "order-record",
    data() {
        return {
            loading: true,
            total: 0,
            data: [],
            dateValue: null,
            searchForm: {
                pageNumber: 1,
                pageSize: 15,
                dateTime: "",
                doctorName: "",
                userName: "",
                status: "",
                moneyFlag: "",
            },
            columns: [
                {
                    title: "序号",
                    type: "index",
                    width: 70,
                    align: "center"
                },
                {
                    title: "就诊日期",
                    key: "dateTime",
                    minWidth: 115,
                    align: "center",
                    tooltip: true
                },
                {
                    title: "时段",
                    key: "step",
                    width: 80,
                    align: "center",
                    render: (h, params) => {
                        return h("span", params.row.step === "0" ? "上午" : "下午");
                    }
                },
                {
                    title: "排号",
                    key: "number",
                    width: 80,
                    align: "center"
                },
                {
                    title: "医生",
                    key: "doctorName",
                    minWidth: 100,
                    align: "center",
                    tooltip: true
                },
                {
                    title: "患者",
                    key: "userName",
                    minWidth: 100,
                    align: "center",
                    tooltip: true
                },
                {
                    title: "挂号费用",
                    key: "moneyData",
                    width: 110,
                    align: "right",
                    render: (h, params) => {
                        return h("span", "¥ " + Number(params.row.moneyData || 0).toFixed(2));
                    }
                },
                {
                    title: "支付情况",
                    width: 110,
                    align: "center",
                    render: (h, params) => {
                        const paid = params.row.moneyFlag === 1;
                        return h("Tag", { props: { color: paid ? "green" : "orange" } }, paid ? "已支付" : "未支付");
                    }
                },
                {
                    title: "挂号状态",
                    width: 110,
                    align: "center",
                    render: (h, params) => {
                        const normal = params.row.status === 0;
                        return h("Tag", { props: { color: normal ? "blue" : "default" } }, normal ? "正常" : "已取消");
                    }
                },
                {
                    title: "挂号时间",
                    key: "createTime",
                    minWidth: 170,
                    align: "center",
                    tooltip: true
                }
            ]
        };
    },
    methods: {
        init() {
            this.getDataList();
        },
        changeDate(e) {
            this.searchForm.dateTime = e || "";
        },
        handleSearch() {
            this.searchForm.pageNumber = 1;
            this.getDataList();
        },
        handleReset() {
            this.dateValue = null;
            this.searchForm = {
                pageNumber: 1,
                pageSize: 15,
                dateTime: "",
                doctorName: "",
                userName: "",
                status: "",
                moneyFlag: "",
            };
            this.getDataList();
        },
        getDataList() {
            this.loading = true;
            let params = {
                pageNumber: this.searchForm.pageNumber,
                pageSize: this.searchForm.pageSize,
                sort: "createTime",
                order: "desc",
            };
            if (this.searchForm.dateTime) {
                params.dateTime = this.searchForm.dateTime;
            }
            if (this.searchForm.doctorName) {
                params.doctorName = this.searchForm.doctorName;
            }
            if (this.searchForm.userName) {
                params.userName = this.searchForm.userName;
            }
            if (this.searchForm.status === 0 || this.searchForm.status === 1) {
                params.status = this.searchForm.status;
            }
            if (this.searchForm.moneyFlag === 0 || this.searchForm.moneyFlag === 1) {
                params.moneyFlag = this.searchForm.moneyFlag;
            }
            getOrderPage(params).then(res => {
                this.loading = false;
                if (res.success) {
                    this.data = res.result.records || [];
                    this.total = res.result.total || 0;
                } else {
                    this.data = [];
                    this.total = 0;
                    this.$Message.warning(res.message);
                }
            }).catch(() => {
                this.loading = false;
            });
        },
        changePage(page) {
            this.searchForm.pageNumber = page;
            this.getDataList();
        },
        changePageSize(size) {
            this.searchForm.pageSize = size;
            this.searchForm.pageNumber = 1;
            this.getDataList();
        }
    },
    mounted() {
        this.init();
    }
};
</script>
