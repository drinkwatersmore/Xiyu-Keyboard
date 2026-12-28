// Everyday English words and abbreviations the English dictionary lacks or lists as rare, although
// people type them in Chinese and Japanese sentences all the time (我用app, 发个PPT). The upstream
// word list is never edited; ProposeEnglish asks this table beside it.

#ifndef KOTOMO_CORE_MIXED_EVERYDAY_ENGLISH_H_
#define KOTOMO_CORE_MIXED_EVERYDAY_ENGLISH_H_

#include <algorithm>
#include <array>
#include <string_view>

namespace kotomo::mixed {

/// Holds one everyday word: its letters in lower case, how it is written, and a probability on the
/// English dictionary's scale (0–255).
struct EverydayWord {
  std::string_view letters;
  std::string_view text;
  int probability;
};

/// The table, sorted by letters (checked by the unit tests).
/// Notes: 180 marks what nearly everyone types, 160 the rest; a word the dictionary already rates
///   higher keeps the dictionary's rating.
inline constexpr std::array kEverydayEnglish = {
    EverydayWord{"adhd", "ADHD", 160},       EverydayWord{"android", "Android", 170},
    EverydayWord{"api", "API", 165},         EverydayWord{"app", "app", 180},
    EverydayWord{"apple", "Apple", 170},     EverydayWord{"atm", "ATM", 165},
    EverydayWord{"bgm", "BGM", 165},         EverydayWord{"bilibili", "bilibili", 165},
    EverydayWord{"btc", "BTC", 165},         EverydayWord{"bug", "bug", 175},
    EverydayWord{"cad", "CAD", 150},         EverydayWord{"cba", "CBA", 160},
    EverydayWord{"cctv", "CCTV", 165},       EverydayWord{"ceo", "CEO", 170},
    EverydayWord{"cfo", "CFO", 160},         EverydayWord{"chatgpt", "ChatGPT", 175},
    EverydayWord{"chrome", "Chrome", 165},   EverydayWord{"claude", "Claude", 165},
    EverydayWord{"copilot", "Copilot", 160}, EverydayWord{"cos", "cos", 150},
    EverydayWord{"cpu", "CPU", 170},         EverydayWord{"csv", "CSV", 160},
    EverydayWord{"cto", "CTO", 160},         EverydayWord{"cursor", "Cursor", 160},
    EverydayWord{"ddl", "DDL", 160},         EverydayWord{"deepseek", "DeepSeek", 170},
    EverydayWord{"demo", "demo", 165},       EverydayWord{"discord", "Discord", 160},
    EverydayWord{"diy", "DIY", 165},         EverydayWord{"dna", "DNA", 165},
    EverydayWord{"docker", "Docker", 160},   EverydayWord{"emo", "emo", 160},
    EverydayWord{"etf", "ETF", 160},         EverydayWord{"excel", "Excel", 175},
    EverydayWord{"facebook", "Facebook", 165}, EverydayWord{"faq", "FAQ", 160},
    EverydayWord{"flag", "flag", 160},       EverydayWord{"gemini", "Gemini", 165},
    EverydayWord{"gif", "GIF", 160},         EverydayWord{"github", "GitHub", 170},
    EverydayWord{"google", "Google", 175},   EverydayWord{"gpt", "GPT", 175},
    EverydayWord{"gpu", "GPU", 165},         EverydayWord{"html", "HTML", 165},
    EverydayWord{"http", "HTTP", 160},       EverydayWord{"https", "HTTPS", 160},
    EverydayWord{"icu", "ICU", 160},         EverydayWord{"id", "ID", 175},
    EverydayWord{"ins", "ins", 160},         EverydayWord{"instagram", "Instagram", 165},
    EverydayWord{"ios", "iOS", 170},         EverydayWord{"ip", "IP", 170},
    EverydayWord{"ipad", "iPad", 175},       EverydayWord{"iphone", "iPhone", 180},
    EverydayWord{"java", "Java", 165},       EverydayWord{"javascript", "JavaScript", 165},
    EverydayWord{"jpg", "JPG", 160},         EverydayWord{"json", "JSON", 165},
    EverydayWord{"kfc", "KFC", 170},         EverydayWord{"kimi", "Kimi", 160},
    EverydayWord{"kol", "KOL", 160},         EverydayWord{"kotlin", "Kotlin", 160},
    EverydayWord{"kpi", "KPI", 170},         EverydayWord{"ktv", "KTV", 175},
    EverydayWord{"linux", "Linux", 165},     EverydayWord{"logo", "logo", 170},
    EverydayWord{"mac", "Mac", 170},         EverydayWord{"macbook", "MacBook", 165},
    EverydayWord{"mbti", "MBTI", 165},       EverydayWord{"mcp", "MCP", 160},
    EverydayWord{"microsoft", "Microsoft", 165}, EverydayWord{"mvp", "MVP", 160},
    EverydayWord{"nas", "NAS", 155},         EverydayWord{"nba", "NBA", 170},
    EverydayWord{"netflix", "Netflix", 165}, EverydayWord{"nfc", "NFC", 165},
    EverydayWord{"offer", "offer", 170},     EverydayWord{"okr", "OKR", 160},
    EverydayWord{"openai", "OpenAI", 165},   EverydayWord{"pdd", "PDD", 160},
    EverydayWord{"pdf", "PDF", 180},         EverydayWord{"php", "PHP", 160},
    EverydayWord{"pk", "PK", 165},           EverydayWord{"png", "PNG", 160},
    EverydayWord{"ppt", "PPT", 180},         EverydayWord{"pr", "PR", 160},
    EverydayWord{"prompt", "prompt", 160},   EverydayWord{"python", "Python", 170},
    EverydayWord{"qq", "QQ", 185},           EverydayWord{"samsung", "Samsung", 165},
    EverydayWord{"sdk", "SDK", 160},         EverydayWord{"sim", "SIM", 160},
    EverydayWord{"siri", "Siri", 160},       EverydayWord{"sop", "SOP", 160},
    EverydayWord{"spa", "SPA", 160},         EverydayWord{"sql", "SQL", 165},
    EverydayWord{"ssd", "SSD", 160},         EverydayWord{"steam", "Steam", 165},
    EverydayWord{"suv", "SUV", 165},         EverydayWord{"tcl", "TCL", 150},
    EverydayWord{"tiktok", "TikTok", 165},   EverydayWord{"token", "token", 165},
    EverydayWord{"twitter", "Twitter", 165}, EverydayWord{"txt", "TXT", 160},
    EverydayWord{"ui", "UI", 165},           EverydayWord{"url", "URL", 165},
    EverydayWord{"usb", "USB", 170},         EverydayWord{"usdt", "USDT", 160},
    EverydayWord{"vip", "VIP", 180},         EverydayWord{"vivo", "vivo", 170},
    EverydayWord{"vlog", "vlog", 165},       EverydayWord{"vpn", "VPN", 175},
    EverydayWord{"vscode", "VS Code", 160},  EverydayWord{"wifi", "WiFi", 180},
    EverydayWord{"windows", "Windows", 170}, EverydayWord{"word", "Word", 170},
    EverydayWord{"wps", "WPS", 170},         EverydayWord{"xbox", "Xbox", 160},
    EverydayWord{"youtube", "YouTube", 170}, EverydayWord{"zip", "ZIP", 155},
};

/// Returns: the table's entry for `letters` (lower case), or null.
constexpr const EverydayWord* FindEveryday(std::string_view letters) {
  const auto found = std::lower_bound(kEverydayEnglish.begin(), kEverydayEnglish.end(), letters,
                                      [](const EverydayWord& w, std::string_view l) { return w.letters < l; });
  return found != kEverydayEnglish.end() && found->letters == letters ? &*found : nullptr;
}

}  // namespace kotomo::mixed

#endif  // KOTOMO_CORE_MIXED_EVERYDAY_ENGLISH_H_
