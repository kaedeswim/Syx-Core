package com.syxcore;

import org.bukkit.Bukkit;

/** Registers the optional PlaceholderAPI / Vault hooks (only if the hook classes were compiled in). */
public final class Hooks {
    private Hooks() {}

    public static void init(SyxCore pl) {
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            try {
                Class<?> c = Class.forName("com.syxcore.hook.PapiHook");
                Object o = c.getConstructor(SyxCore.class).newInstance(pl);
                c.getMethod("register").invoke(o);
                pl.getLogger().info("PlaceholderAPI: placeholders %syx_rank%, %syx_prefix%, %syx_suffix%... registrados.");
            } catch (ClassNotFoundException e) {
                pl.getLogger().warning("PlaceholderAPI detectado, pero SyxCore se compiló sin su hook. Copia PlaceholderAPI.jar a libs/ y recompila con build.bat.");
            } catch (Throwable t) {
                pl.getLogger().warning("No se pudo registrar el hook de PlaceholderAPI: " + t);
            }
        }
        if (Bukkit.getPluginManager().getPlugin("Vault") != null) {
            try {
                Class<?> c = Class.forName("com.syxcore.hook.VaultHook");
                c.getMethod("register", SyxCore.class).invoke(null, pl);
                pl.getLogger().info("Vault: SyxCore registrado como proveedor de permisos y chat (prefijos/sufijos).");
            } catch (ClassNotFoundException e) {
                pl.getLogger().warning("Vault detectado, pero SyxCore se compiló sin su hook. Copia Vault.jar a libs/ y recompila con build.bat.");
            } catch (Throwable t) {
                pl.getLogger().warning("No se pudo registrar el hook de Vault: " + t);
            }
        }
    }
}
