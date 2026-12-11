package com.zhyq.park.parkapp;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ParkAppControllerTest {
    @Test void platesAreNormalisedAndValidated() {
        assertThat(ParkAppController.plate("粤A·86K29挂")).isEqualTo("粤A86K29挂");
        assertThat(ParkAppController.plate("粤a d92816")).isEqualTo("粤AD92816");
        assertThat(ParkAppController.plate("粤A5M702")).isEqualTo("粤A5M702");
        assertThat(ParkAppController.plate("12345")).isNull();
        assertThat(ParkAppController.plate("粤A")).isNull();
    }

    @Test void tenantRosterStaffSeeOnlyTheirOwnRecordsAndNoBills() {
        var staff = new ParkAppContext.Me("pk_tstaff", 31L, false, 21L, "星辰云仓", "李四", null, "13900139031", ParkAppContext.Caps.TENANT_STAFF);
        var contact = new ParkAppContext.Me("pk_tenant", 21L, false, 21L, "星辰云仓", "王五", null, "13800138021", ParkAppContext.Caps.TENANT);
        assertThat(staff.ownRecordsOnly()).isTrue();
        assertThat(staff.subject()).isEqualTo("pk_tstaff:31");
        assertThat(staff.caps().bills()).isFalse();
        assertThat(contact.ownRecordsOnly()).isFalse();
        assertThat(contact.caps().bills()).isTrue();
    }
}
