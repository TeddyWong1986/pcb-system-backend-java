package com.pcb.leadintelligence.platform.persistence.mapper;

/**
 * {@code aggregateStats} 的投影：total 与 A–D/unknown 计数。
 *
 * <p>字段名与 SQL 别名一一对应（map-underscore-to-camel-case 关闭时也能对上，
 * 因为别名本身就是 camelCase）。
 */
public class CompanyGradeAggregate {

    private long total;
    private long a;
    private long b;
    private long c;
    private long d;
    private long unknown;

    public long getTotal() {
        return total;
    }

    public void setTotal(long total) {
        this.total = total;
    }

    public long getA() {
        return a;
    }

    public void setA(long a) {
        this.a = a;
    }

    public long getB() {
        return b;
    }

    public void setB(long b) {
        this.b = b;
    }

    public long getC() {
        return c;
    }

    public void setC(long c) {
        this.c = c;
    }

    public long getD() {
        return d;
    }

    public void setD(long d) {
        this.d = d;
    }

    public long getUnknown() {
        return unknown;
    }

    public void setUnknown(long unknown) {
        this.unknown = unknown;
    }
}
