# Market Mind AI

Android (Kotlin + Jetpack Compose) trading-style app: watchlist with live sparklines, charts,
virtual portfolio, paper orders, and explainable AI signals (SMA crossover, RSI, momentum).

> **Important:** prices are simulated and orders are paper trades with virtual ₹10,00,000.
> To trade real money you must integrate a SEBI-registered broker API (Zerodha Kite Connect,
> Upstox, Angel One SmartAPI, ...) and meet the broker/exchange compliance requirements.
> Signals are educational, not investment advice.

## Get the APK (no local Android Studio needed)

1. Push this folder to a GitHub repo (see below).
2. Open the repo's **Actions** tab, run **Release APK** (or push a tag such as `v1.0.0`).
3. Download `MarketMindAI.apk` from the workflow artifacts or the GitHub Release.
4. Copy to your phone and install (allow "install unknown apps").

## Push to GitHub

```bash
cd market-mind-ai
git init && git add . && git commit -m "Market Mind AI"
git branch -M main
git remote add origin https://github.com/<you>/market-mind-ai.git
git push -u origin main
```

## Build locally

Needs JDK 17, Android SDK (platform 35) and Gradle 8.10+:

```bash
gradle :app:assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
```

## Roadmap to a live product

- Real market data feed (broker WebSocket) in `MarketViewModel.tick()`
- Broker order API in `buy()` / `sell()`, login + TOTP
- Own release keystore + Play Store listing, privacy policy, SEBI/RBI disclosures
