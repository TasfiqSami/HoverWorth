# HoverWorth

Shows what every item is worth when you hover over it. Prices come from your EconomyShopGUI shops, from `worth.yml`, or both.

- Paper 26.3, Java 25, Folia supported
- Needs the [PacketEvents](https://github.com/retrooper/packetevents/releases) plugin (2.14.0 or newer)
- EconomyShopGUI and EconomyShopGUI-Premium are optional

## Install

1. Put `HoverWorth-<version>-paper-26.3.jar` and PacketEvents in `plugins/`.
2. Start the server. Edit `plugins/HoverWorth/config.yml` if you want a different look.
3. `/hoverworth reload` after changing any file, shop prices included.

## Where prices come from

| `settings.integration` | Behaviour |
| --- | --- |
| `auto` (default) | Reads EconomyShopGUI when installed, otherwise UltimateShop when installed, then uses `worth.yml` |
| `EconomyShopGUI` | Always reads the EconomyShopGUI shop files |
| `UltimateShop` | Always reads UltimateShop shop files and shared prices |
| `none` | Only `worth.yml` |

`worth.yml` is always used as a fallback for items the shop does not sell, and it is the only source of item descriptions.

From EconomyShopGUI files HoverWorth reads `sell`, the Premium `sell-prices` list (Vault entries), `stack-size`, enchantments, potion types and ominous bottle strength, on normal and rotating shops. From UltimateShop it reads vanilla products under `shops/*.yml`, resolves `shared_prices/*.yml`, prefers Vault prices, and displays each item's sell price (or buy price when no sell price is configured). Custom-hook products without a vanilla material are skipped.

## The lore line

The line is one MiniMessage string, so hex colours and gradients work:

```yaml
settings:
  lore-message: "<gradient:#FFD86B:#FF9A3C>✦ Worth</gradient> <#6B7089>»</#6B7089> <#6EF3C5>{currency-symbol}{worth}</#6EF3C5> <#6B7089>per piece</#6B7089>"
```

Every item gets one of three lines:

| Line | When | Setting |
| --- | --- | --- |
| `✦ Worth » $40 per piece` | the item can be sold | `lore-message` |
| `✦ Worth » $120 buy price` | the shop sells it but does not buy it back | `lore-buy-message` |
| `✦ Worth » Not sellable` | no price anywhere | `lore-unpriced-message`, hide with `show-unpriced: false` |

Placeholders: `{currency-symbol}` and `{worth}`. `settings.number-format` controls how the number is written (`#,##0.##` gives `1,250` or `2.5`).

All command messages live in `messages.yml` with the same format.

## Commands

| Command | Permission | |
| --- | --- | --- |
| `/hoverworth reload` (or `/hw reload`, `/hwreload`) | `hoverworth.reload` | Reloads config, worth.yml, messages and shop prices |
| `/hoverworth info` | `hoverworth.reload` | Shows the version and how many prices are loaded |

## Building

```
mvn clean package
```

Pushing to `master` builds the plugin with GitHub Actions and publishes it as a release.
