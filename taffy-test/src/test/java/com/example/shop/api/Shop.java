package com.example.shop.api;

import com.example.shop.api.event.ShopOpened;
import org.bukkit.inventory.ItemStack;
import so.alaz.taffy.test.CapturedLog;

import java.util.List;

/** Names a Bukkit type, a Taffy type and types of its own root package, each in a public signature. */
public interface Shop extends Priced {

    ItemStack icon();

    Receipt buy(String item, int amount);

    List<ShopOpened> openings();

    CapturedLog audit();
}
