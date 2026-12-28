use super::{Page, Ptr, c_ulong};
unsafe extern "C" {
    fn FPDFText_LoadPage(page: Ptr) -> Ptr;
    fn FPDFText_ClosePage(text: Ptr);
    fn FPDFText_FindStart(text: Ptr, query: *const u16, flags: c_ulong, start: i32) -> Ptr;
    fn FPDFText_FindNext(find: Ptr) -> i32;
    fn FPDFText_FindClose(find: Ptr);
    fn FPDFText_GetSchResultIndex(find: Ptr) -> i32;
    fn FPDFText_GetSchCount(find: Ptr) -> i32;
    fn FPDFText_CountRects(text: Ptr, start: i32, len: i32) -> i32;
    fn FPDFText_GetRect(
        text: Ptr,
        i: i32,
        l: *mut f64,
        t: *mut f64,
        r: *mut f64,
        b: *mut f64,
    ) -> i32;
    fn FPDF_PageToDevice(
        page: Ptr,
        x: i32,
        y: i32,
        w: i32,
        h: i32,
        turn: i32,
        px: f64,
        py: f64,
        dx: *mut i32,
        dy: *mut i32,
    ) -> i32;
}

impl Page<'_> {
    // Each hit is stored as [number of rectangles, left, top, right, bottom, ...]
    // in a normalized 10000 x 10000 display space, accounting for PDF rotation.
    pub fn search(&self, mut query: Vec<u16>, exact: bool, turn: i32) -> Vec<i32> {
        let mut hits = Vec::new();
        if query.is_empty() || query.len() > 512 || query.contains(&0) || !(0..4).contains(&turn) {
            return hits;
        }
        query.push(0);
        unsafe {
            let text = FPDFText_LoadPage(self.0);
            if text.is_null() {
                return hits;
            }
            let find = FPDFText_FindStart(text, query.as_ptr(), exact as c_ulong, 0);
            if !find.is_null() {
                let point = |x, y| {
                    let (mut a, mut b) = (0, 0);
                    (FPDF_PageToDevice(self.0, 0, 0, 10000, 10000, turn, x, y, &mut a, &mut b) != 0)
                        .then_some((a, b))
                };
                while hits.len() < 65536 && FPDFText_FindNext(find) != 0 {
                    let n = FPDFText_CountRects(
                        text,
                        FPDFText_GetSchResultIndex(find),
                        FPDFText_GetSchCount(find),
                    );
                    let pos = hits.len();
                    hits.push(0);
                    for i in 0..n.min(128) {
                        let (mut l, mut t, mut r, mut b) = (0., 0., 0., 0.);
                        if FPDFText_GetRect(text, i, &mut l, &mut t, &mut r, &mut b) == 0 {
                            continue;
                        }
                        if let (Some((x, y)), Some((u, v))) = (point(l, t), point(r, b)) {
                            hits[pos] += 1;
                            hits.extend([x.min(u), y.min(v), x.max(u), y.max(v)]);
                        }
                    }
                }
                FPDFText_FindClose(find);
            }
            FPDFText_ClosePage(text);
        }
        hits
    }
}

impl super::Document {
    pub fn text(&self, index: i32) -> String {
        unsafe extern "C" {
            fn FPDFText_CountChars(text: Ptr) -> i32;
            fn FPDFText_GetUnicode(text: Ptr, i: i32) -> u32;
            fn FPDF_GetDocPermissions(doc: Ptr) -> c_ulong;
        }
        let Some(page) = self.page(index) else {
            return String::new();
        };
        unsafe {
            if FPDF_GetDocPermissions(self.raw) & 16 == 0 {
                return String::new();
            }
            let text = FPDFText_LoadPage(page.0);
            if text.is_null() {
                return String::new();
            }
            let value = (0..FPDFText_CountChars(text).min(250000))
                .filter_map(|i| char::from_u32(FPDFText_GetUnicode(text, i)))
                .filter(|c| *c != '\0')
                .collect::<String>();
            FPDFText_ClosePage(text);
            value
        }
    }
}
