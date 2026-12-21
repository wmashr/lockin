// Clean default focus reminders shown when the user has not yet added
// custom quotes (or generated quotes via Gemini) in LockIn Settings.

const DEFAULT_QUOTES: &[&str] = &[
    "Stay locked in. Your future self will thank you.",
    "Close this distraction and finish what you started.",
    "Discipline beats motivation. Back to work.",
    "Tip: Add your own custom quotes or generate them with Gemini in LockIn Settings.",
];

pub fn random_quote_from(custom_quotes: &[String], seed: u64) -> (usize, usize, String) {
    if !custom_quotes.is_empty() {
        let total = custom_quotes.len();
        let idx = (seed as usize) % total;
        return (idx + 1, total, custom_quotes[idx].clone());
    }
    let total = DEFAULT_QUOTES.len();
    let idx = (seed as usize) % total;
    (idx + 1, total, DEFAULT_QUOTES[idx].to_string())
}
