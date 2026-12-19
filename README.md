# MarketMind AI — Testing APK

Android-first prototype for market behaviour exploration and simulated paper trading.

## Build
GitHub Actions builds a debug APK on every push to `main`. Open the **Actions** tab, select **Build MarketMind AI APK**, and download the `MarketMindAI-testing-APK` artifact from a successful run.

## Current testing scope
- Dark fintech dashboard and NIFTY 50 / BANK NIFTY / SENSEX demo selector.
- Simulated index movements and illustrative indicator values.
- ₹5,00,000 virtual wallet with basic long/short paper position open/close.
- No broker connectivity and no real orders.

## Important limitations
This is an initial UI/paper-trading prototype. It does not provide live NSE/BSE quotes, verified forecasting, a full options simulator, historical charts, or production-grade order/risk management. All displayed market values and signals are simulated or illustrative.
