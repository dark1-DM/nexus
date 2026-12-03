package dev.nexus.shop;

/** Result of one buy or sell: how many units/items changed hands for how much money. */
public record Transaction(ShopResult result, ShopItem item, int units, int items, double money) {

    public static Transaction fail(ShopResult result, ShopItem item) {
        return new Transaction(result, item, 0, 0, 0);
    }
}
