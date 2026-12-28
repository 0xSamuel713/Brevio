use super::{Document, Ptr, c_ulong};
use std::{collections::HashSet, ptr::null_mut};

unsafe extern "C" {
    fn FPDFLink_GetAnnotRect(link: Ptr, rect: *mut [f32; 4]) -> i32;
    fn FPDF_PageToDevice(
        page: Ptr,
        x: i32,
        y: i32,
        w: i32,
        h: i32,
        turn: i32,
        xp: f64,
        yp: f64,
        px: *mut i32,
        py: *mut i32,
    ) -> i32;
    fn FPDFPage_GetAnnotCount(page: Ptr) -> i32;
    fn FPDFPage_GetAnnot(page: Ptr, index: i32) -> Ptr;
    fn FPDFPage_CloseAnnot(annot: Ptr);
    fn FPDFAnnot_GetStringValue(
        annot: Ptr,
        key: *const std::ffi::c_char,
        buf: *mut u16,
        len: c_ulong,
    ) -> c_ulong;
    fn FPDFBookmark_GetFirstChild(doc: Ptr, parent: Ptr) -> Ptr;
    fn FPDFBookmark_GetNextSibling(doc: Ptr, item: Ptr) -> Ptr;
    fn FPDFBookmark_GetTitle(item: Ptr, buf: Ptr, len: c_ulong) -> c_ulong;
    fn FPDFBookmark_GetDest(doc: Ptr, item: Ptr) -> Ptr;
    fn FPDFBookmark_GetAction(item: Ptr) -> Ptr;
    fn FPDFDest_GetDestPageIndex(doc: Ptr, dest: Ptr) -> i32;
    fn FPDFAction_GetType(action: Ptr) -> c_ulong;
    fn FPDFAction_GetDest(doc: Ptr, action: Ptr) -> Ptr;
    fn FPDFAction_GetURIPath(doc: Ptr, action: Ptr, buf: Ptr, len: c_ulong) -> c_ulong;
    fn FPDFLink_Enumerate(page: Ptr, start: *mut i32, link: *mut Ptr) -> i32;
    fn FPDFLink_GetDest(doc: Ptr, link: Ptr) -> Ptr;
    fn FPDFLink_GetAction(link: Ptr) -> Ptr;
    fn FPDFDoc_GetAttachmentCount(doc: Ptr) -> i32;
    fn FPDFDoc_GetAttachment(doc: Ptr, index: i32) -> Ptr;
    fn FPDFAttachment_GetName(item: Ptr, buf: *mut u16, len: c_ulong) -> c_ulong;
    fn FPDFAttachment_GetFile(item: Ptr, buf: Ptr, len: c_ulong, out: *mut c_ulong) -> i32;
}

fn wide(get: impl Fn(*mut u16, c_ulong) -> c_ulong) -> String {
    let bytes = get(null_mut(), 0);
    if !(2..=4096).contains(&bytes) || !bytes.is_multiple_of(2) {
        return String::new();
    }
    let mut buf = vec![0; bytes as usize / 2];
    if get(buf.as_mut_ptr(), bytes) != bytes {
        return String::new();
    }
    String::from_utf16_lossy(&buf[..buf.len() - 1]).replace(char::is_control, " ")
}

impl Document {
    fn destination(&self, mut dest: Ptr, action: Ptr) -> Option<i32> {
        unsafe {
            if dest.is_null() && !action.is_null() && FPDFAction_GetType(action) == 1 {
                dest = FPDFAction_GetDest(self.raw, action);
            }
            if dest.is_null() {
                return None;
            }
            let page = FPDFDest_GetDestPageIndex(self.raw, dest);
            (0..self.count).contains(&page).then_some(page)
        }
    }

    // Newline-delimited numeric target and label. Labels never supply protocol fields.
    pub fn navigation(&self, kind: i32, index: i32) -> String {
        let mut result = String::new();
        unsafe {
            match kind {
                0 => {
                    let mut stack =
                        vec![(FPDFBookmark_GetFirstChild(self.raw, null_mut()), 0usize)];
                    let mut seen = HashSet::new();
                    while let Some((item, depth)) = stack.pop() {
                        if item.is_null() || !seen.insert(item) {
                            continue;
                        }
                        if seen.len() > 4096 || result.len() > 524288 {
                            break;
                        }
                        if let Some(p) = self.destination(
                            FPDFBookmark_GetDest(self.raw, item),
                            FPDFBookmark_GetAction(item),
                        ) {
                            let label = wide(|b, n| FPDFBookmark_GetTitle(item, b.cast(), n));
                            result
                                .push_str(&format!("{p}\t{}{label}\n", "  ".repeat(depth.min(8))));
                        }
                        stack.push((FPDFBookmark_GetNextSibling(self.raw, item), depth));
                        if depth < 32 {
                            stack.push((FPDFBookmark_GetFirstChild(self.raw, item), depth + 1))
                        }
                    }
                }
                1 | 10..=13 => {
                    let Some(page) = self.page(index) else {
                        return result;
                    };
                    let mut start = 0;
                    let mut link = null_mut();
                    for _ in 0..1024 {
                        if FPDFLink_Enumerate(page.0, &mut start, &mut link) == 0
                            || link.is_null()
                            || result.len() > 524288
                        {
                            break;
                        }
                        let mut prefix = String::new();
                        if kind >= 10 {
                            let mut rect = [0f32; 4];
                            if FPDFLink_GetAnnotRect(link, &mut rect) == 0 {
                                continue;
                            }
                            let point = |x: f32, y: f32| {
                                let (mut a, mut b) = (0, 0);
                                (FPDF_PageToDevice(
                                    page.0,
                                    0,
                                    0,
                                    10000,
                                    10000,
                                    kind - 10,
                                    x.into(),
                                    y.into(),
                                    &mut a,
                                    &mut b,
                                ) != 0)
                                    .then_some((a, b))
                            };
                            let Some((x, y)) = point(rect[0], rect[1]) else {
                                continue;
                            };
                            let Some((u, v)) = point(rect[2], rect[3]) else {
                                continue;
                            };
                            prefix =
                                format!("{},{},{},{}\t", x.min(u), y.min(v), x.max(u), y.max(v));
                        }
                        let action = FPDFLink_GetAction(link);
                        if let Some(p) = self.destination(FPDFLink_GetDest(self.raw, link), action)
                        {
                            result.push_str(&format!("{p}\t{prefix}第 {} 页\n", p + 1));
                        } else if !action.is_null() && FPDFAction_GetType(action) == 3 {
                            let mut url = [0u8; 4096];
                            let n = FPDFAction_GetURIPath(
                                self.raw,
                                action,
                                url.as_mut_ptr().cast(),
                                4096,
                            ) as usize;
                            if (2..=4096).contains(&n)
                                && let Ok(s) = std::str::from_utf8(&url[..n - 1])
                                && !s.contains(char::is_control)
                                && (s.starts_with("https://") || s.starts_with("http://"))
                            {
                                result.push_str(&format!("-1\t{prefix}{s}\n"));
                            }
                        }
                    }
                }
                2 => {
                    for i in 0..FPDFDoc_GetAttachmentCount(self.raw).min(1024) {
                        let item = FPDFDoc_GetAttachment(self.raw, i);
                        if item.is_null() {
                            continue;
                        }
                        let name = wide(|b, n| FPDFAttachment_GetName(item, b, n));
                        result.push_str(&format!("{i}\t{name}\n"));
                        if result.len() > 524288 {
                            break;
                        }
                    }
                }
                4 => {
                    let Some(page) = self.page(index) else {
                        return result;
                    };
                    for i in 0..FPDFPage_GetAnnotCount(page.0).min(4096) {
                        let item = FPDFPage_GetAnnot(page.0, i);
                        if item.is_null() {
                            continue;
                        }
                        let note =
                            wide(|b, n| FPDFAnnot_GetStringValue(item, c"Contents".as_ptr(), b, n));
                        FPDFPage_CloseAnnot(item);
                        if !note.is_empty() {
                            result.push_str(&format!("{index}\t第 {} 页 · {note}\n", index + 1));
                        }
                        if result.len() > 524288 {
                            break;
                        }
                    }
                }
                _ => {}
            }
        }
        result
    }

    pub fn attachment(&self, index: i32) -> Option<Vec<u8>> {
        unsafe {
            if !(0..FPDFDoc_GetAttachmentCount(self.raw)).contains(&index) {
                return None;
            }
            let item = FPDFDoc_GetAttachment(self.raw, index);
            let mut n = 0;
            if item.is_null()
                || FPDFAttachment_GetFile(item, null_mut(), 0, &mut n) == 0
                || n > 16 * 1024 * 1024
            {
                return None;
            }
            let mut data = vec![0; n as usize];
            let mut actual = 0;
            if FPDFAttachment_GetFile(item, data.as_mut_ptr().cast(), n, &mut actual) == 0
                || n != actual
            {
                return None;
            }
            Some(data)
        }
    }
}
