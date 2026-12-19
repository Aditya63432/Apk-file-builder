# Market Mind AI: personal intraday trading assistant (Android)

Decision-support app for **intraday NSE stocks and Nifty / Bank Nifty options**. Read-only: it never places orders.

## Features
- **Market:** live LTP for Nifty 50, Bank Nifty and your watchlist (Upstox API, polled every 5 s). Daily-loss-limit warning.
- **Analyze:** 1-minute chart with VWAP, EMA 9/21, RSI, opening-range breakout, plus a plain-English reason list and cautions. LONG BIAS / SHORT BIAS / WAIT signal.
- **Scenario check:** 3000-run Monte Carlo from today's volatility: chance of hitting target vs stop, average result in R.
- **Risk:** position size from your capital and risk %, target, reward, margin warnings. Stock mode and option-buying mode (lots, delta-based what-if table).
- **Journal:** log closed trades with your emotion; win rate, profit factor and "your worst results come when you feel X" pattern.
- **More:** price alerts (while the app is open), market news headlines with a rough tone tag, settings.

Without an Upstox token the app runs in **demo mode** with simulated prices.

## Setup
1. Install the APK from the repo's Releases page.
2. In the app: More > Settings. Paste your Upstox token (read-only Analytics Token or the daily access token), set capital, risk %, daily loss limit.
3. Verify the instrument keys of watchlist stocks (`NSE_EQ|<ISIN>`); add your own with "+ Add stock".

## Build
GitHub Actions (`.github/workflows/build-apk.yml`) builds `MarketMindAI.apk` on every push to `main` and publishes it as a GitHub Release.

## Limits
Signals are rule-based maths on recent prices, not predictions or advice. No live option chain yet, no background alerts, no order placement. Trading can lose money quickly.
