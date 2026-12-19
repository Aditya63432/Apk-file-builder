# Market Mind AI: personal intraday trading assistant (Android)

Decision-support app for **intraday NSE stocks and Nifty / Bank Nifty options**. Read-only: it never places orders.

## Tabs
- **Market:** live prices (Upstox API, every 5 s), trading-session guide for the IST day, discipline dashboard (P&L, trades, loss streak), watchlist.
- **Analyze:** candlestick chart (1m/5m/15m) with volume, EMA 9/21, VWAP, pivots; signal meter with reasons; multi-timeframe trend; market regime (trending vs choppy) and volatility; RSI, MACD, Bollinger, Supertrend; candlestick patterns; previous-day pivots, CPR and gap; auto trade plan (entry, stop, T1, T2, room to next level, trailing rule); 8-point pre-trade checklist with an A/B/C grade; Monte Carlo what-if.
- **Options:** Black-Scholes pricing, Greeks, implied volatility from your premium, breakeven and chance of profit, strike ladder, what-if grid with time decay and IV change, lot sizing from your stop.
- **Trades:** open positions with live P&L, R-multiple, stop/+1R/target alerts and breakeven button; journal with emotion tags, equity curve, expectancy, profit factor, drawdown, average R; position-size calculator.
- **More:** price alerts, news headlines, settings (capital, risk %, daily loss, max trades, loss-streak limit, Upstox token).

Without an Upstox token the app runs in **demo mode** with simulated prices.

## Setup
1. Install the APK from the repo's Releases page.
2. In the app: More > Settings. Paste your Upstox token, set capital, risk and discipline rules.
3. Verify the instrument keys of watchlist stocks (`NSE_EQ|<ISIN>`); add your own with "+ Add stock".

## Build
GitHub Actions (`.github/workflows/build-apk.yml`) builds `MarketMindAI.apk` on every push to `main` and publishes it as a GitHub Release.

## Limits
Signals are rule-based maths on recent prices, not predictions or advice. Option values are Black-Scholes estimates. No live option chain, no background alerts, no order placement. Trading can lose money quickly.
