package com.sitakobuildcreative.util;

import org.bukkit.inventory.ItemStack;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * Lossless Paper 1.20.1 ItemStack[] binary serializer using {@link ItemStack#serializeAsBytes()}
 * and {@link ItemStack#deserializeBytes(byte[])}. Preserves Slimefun NBT, EcoEnchants, SitakoItems,
 * custom lore, shulker box contents, and all vanilla/Paper metadata.
 */
public final class InventorySerializer {

    private InventorySerializer() {
    }

    public static byte[] serializeArray(ItemStack[] items) throws IOException {
        if (items == null) {
            return new byte[0];
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(baos)) {
            out.writeInt(items.length);
            for (ItemStack item : items) {
                if (item == null || item.getType().isAir()) {
                    out.writeInt(0);
                } else {
                    byte[] raw = item.serializeAsBytes();
                    out.writeInt(raw.length);
                    out.write(raw);
                }
            }
        }
        return baos.toByteArray();
    }

    public static ItemStack[] deserializeArray(byte[] data) throws IOException {
        if (data == null || data.length == 0) {
            return new ItemStack[0];
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int len = in.readInt();
            if (len < 0 || len > 256) {
                throw new IOException("Invalid serialized inventory length: " + len);
            }
            ItemStack[] items = new ItemStack[len];
            for (int i = 0; i < len; i++) {
                int itemLen = in.readInt();
                if (itemLen <= 0) {
                    items[i] = null;
                } else {
                    byte[] raw = new byte[itemLen];
                    in.readFully(raw);
                    items[i] = ItemStack.deserializeBytes(raw);
                }
            }
            return items;
        }
    }

    public static byte[] serializeSingle(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return new byte[0];
        }
        return item.serializeAsBytes();
    }

    public static ItemStack deserializeSingle(byte[] data) {
        if (data == null || data.length == 0) {
            return null;
        }
        return ItemStack.deserializeBytes(data);
    }
}
