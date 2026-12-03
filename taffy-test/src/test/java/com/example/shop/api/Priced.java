package com.example.shop.api;

import java.math.BigDecimal;

interface Priced {

    BigDecimal price(String item);
}
