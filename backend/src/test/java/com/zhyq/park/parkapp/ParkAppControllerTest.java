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
}
