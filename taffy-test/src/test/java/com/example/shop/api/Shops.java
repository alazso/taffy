package com.example.shop.api;

import org.bukkit.plugin.Plugin;

import java.util.logging.Logger;

/** Holds a logger through a static field of its own type, and a plugin in a static field. */
final class Shops {

    static Shops instance;
    static Plugin owner;
    Logger logger;

    private Shops() {
    }
}
