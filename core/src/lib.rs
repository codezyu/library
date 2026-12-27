//! Return source paragraph ordinals, never answer text or guessed page numbers.
use std::collections::HashSet;

fn tokens(text: &str) -> HashSet<String> {
    let mut result = HashSet::new();
    let mut last = None;
    let mut word = String::new();
    for c in text.chars().chain([' ']) {
        if c.is_ascii_alphanumeric() {
            word.push(c.to_ascii_lowercase());
        } else if !word.is_empty() {
            result.insert(std::mem::take(&mut word));
        }
        if c.is_alphanumeric() && !c.is_ascii() {
            if let Some(prev) = last {
                result.insert(format!("{prev}{c}"));
            }
            result.insert(c.to_string());
            last = Some(c);
        } else {
            last = None;
        }
    }
    result
}

fn rank(query: &str, paragraphs: &str, limit: usize) -> Vec<i32> {
    let words = tokens(query);
    let mut scored: Vec<_> = paragraphs
        .split('\u{1e}')
        .enumerate()
        .filter_map(|(i, line)| {
            let score: usize = tokens(line)
                .intersection(&words)
                .map(|s| if s.chars().count() > 1 { 5 } else { 1 })
                .sum();
            (score > 0).then_some((std::cmp::Reverse(score), i))
        })
        .collect();
    scored.sort_unstable();
    scored
        .into_iter()
        .take(limit)
        .map(|(_, i)| i as i32)
        .collect()
}

#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_codezyu_library_Retrieval_rank(
    mut env: jni::JNIEnv,
    _: jni::objects::JObject,
    query: jni::objects::JString,
    paragraphs: jni::objects::JString,
    limit: i32,
) -> jni::sys::jintArray {
    let get = |env: &mut jni::JNIEnv, s: &jni::objects::JString| -> String {
        env.get_string(s).map(Into::into).unwrap_or_default()
    };
    let selected = rank(
        &get(&mut env, &query),
        &get(&mut env, &paragraphs),
        limit as usize,
    );
    let Ok(arr) = env.new_int_array(selected.len() as i32) else {
        return std::ptr::null_mut();
    };
    if env.set_int_array_region(&arr, 0, &selected).is_err() {
        return std::ptr::null_mut();
    }
    arr.into_raw()
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn chinese_phrase_before_single_chars() {
        assert_eq!(
            rank("谁撑红伞", "红色\u{1e}有人撑红伞\u{1e}河水", 2),
            vec![1, 0]
        );
    }
    #[test]
    fn stable_ordinals_and_empty_queries() {
        let text = "Oranges\u{1e}\u{1e}oranges";
        assert_eq!(rank("ORANGES", text, 4), vec![0, 2]);
        assert!(rank("", text, 5).is_empty());
        assert!(rank("river", text, 1).is_empty());
    }
}
