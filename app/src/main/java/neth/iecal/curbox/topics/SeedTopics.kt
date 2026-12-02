package neth.iecal.curbox.topics

/** The topics the library starts with. The daily review extends them from real searches. */
object SeedTopics {
    const val CATEGORY_NEWS = "News and politics"
    const val CATEGORY_MONEY = "Money"

    fun all(nowMs: Long): List<Topic> = listOf(
        Topic(
            id = "seed_stocks",
            name = "Stocks",
            category = CATEGORY_MONEY,
            terms = listOf(
                "stock", "stock price", "stock market", "share price", "shares price", "ticker",
                "nasdaq", "dow jones", "s&p 500", "s&p", "sp500", "ta35", "ta 35", "ta125", "ta 125",
                "premarket", "pre market", "after hours", "earnings report", "market cap",
                "yahoo finance", "google finance", "etf",
                "מניה", "מניות", "בורסה", "בורסת תל אביב", "מדד ת\"א", "ת\"א 35", "ת\"א 125",
                "נאסד\"ק", "דאו ג'ונס", "שוק ההון", "תיק השקעות", "שער המניה", "מסחר מוקדם"
            ),
            domains = listOf(
                "finance.yahoo.com", "investing.com", "marketwatch.com", "tradingview.com",
                "bizportal.co.il", "market.tase.co.il", "stockanalysis.com"
            ),
            createdAtMs = nowMs
        ),
        Topic(
            id = "seed_iran",
            name = "Iran",
            category = CATEGORY_NEWS,
            terms = listOf(
                "iran", "iranian", "tehran", "khamenei", "irgc", "islamic republic",
                "revolutionary guard", "fordow", "natanz",
                "איראן", "אירן", "איראני", "איראנית", "איראנים", "טהרן", "חמינאי", "חמנאי",
                "משמרות המהפכה", "הרפובליקה האסלאמית", "פורדו", "נתנז"
            ),
            createdAtMs = nowMs
        ),
        Topic(
            id = "seed_coalition",
            name = "Israeli coalition talks",
            category = CATEGORY_NEWS,
            terms = listOf(
                "coalition talks", "coalition negotiations", "israel coalition", "israeli coalition",
                "israel government formation", "israel election", "israeli election", "israel polls",
                "knesset", "netanyahu", "likud", "yesh atid", "lapid", "eisenkot", "gantz",
                "ben gvir", "smotrich",
                "קואליציה", "קואליציוני", "קואליציונית", "הרכבת ממשלה", "הרכבת הממשלה",
                "משא ומתן קואליציוני", "ממשלת אחדות", "כנסת", "בחירות", "סקר מנדטים", "מנדטים",
                "נתניהו", "ביבי", "ליכוד", "יש עתיד", "לפיד", "בנט", "איזנקוט", "גנץ",
                "בן גביר", "סמוטריץ'"
            ),
            createdAtMs = nowMs
        ),
    )
}
