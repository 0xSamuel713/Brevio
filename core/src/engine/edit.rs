//! Apply a page's draft to a separate document. Never write through the source FD.
use super::{Document, Page, Ptr, c_ulong};
use std::{ffi::c_char, fs::File, io::Write};
#[repr(C)]
struct Writer {
    version: i32,
    block: unsafe extern "C" fn(*mut Writer, *const u8, c_ulong) -> i32,
    file: Ptr,
    failed: bool,
}
unsafe extern "C" fn block(writer: *mut Writer, data: *const u8, n: c_ulong) -> i32 {
    if n == 0 {
        return 1;
    }
    if data.is_null() || n as usize > isize::MAX as usize {
        return 0;
    }
    let state = unsafe { &mut *writer };
    if state.failed {
        return 0;
    }
    let bytes = unsafe { std::slice::from_raw_parts(data, n as usize) };
    state.failed = unsafe { &mut *state.file.cast::<File>() }
        .write_all(bytes)
        .is_err();
    (!state.failed) as i32
}
unsafe extern "C" {
    fn FPDF_GetSignatureCount(doc: Ptr) -> i32;
    fn FPDF_GetDocPermissions(doc: Ptr) -> c_ulong;
    fn FPDF_DeviceToPage(
        page: Ptr,
        x: i32,
        y: i32,
        w: i32,
        h: i32,
        turn: i32,
        dx: i32,
        dy: i32,
        xp: *mut f64,
        yp: *mut f64,
    ) -> i32;
    fn FPDFPage_CreateAnnot(page: Ptr, kind: i32) -> Ptr;
    fn FPDFPage_CloseAnnot(item: Ptr);
    fn FPDFAnnot_SetRect(item: Ptr, rect: *const [f32; 4]) -> i32;
    fn FPDFAnnot_SetColor(item: Ptr, kind: i32, r: u32, g: u32, b: u32, a: u32) -> i32;
    fn FPDFAnnot_SetStringValue(item: Ptr, key: *const c_char, value: *const u16) -> i32;
    fn FPDFAnnot_SetBorder(item: Ptr, x: f32, y: f32, width: f32) -> i32;
    fn FPDFAnnot_SetFlags(item: Ptr, flags: i32) -> i32;
    fn FPDFAnnot_AppendAttachmentPoints(item: Ptr, points: *const [f32; 8]) -> i32;
    fn FPDFAnnot_AddInkStroke(item: Ptr, points: *const [f32; 2], count: usize) -> i32;
    fn FPDF_SaveAsCopy(doc: Ptr, writer: *mut Writer, flags: c_ulong) -> i32;
    #[cfg(test)]
    fn FPDFPage_GetAnnotCount(page: Ptr) -> i32;
}
struct Annot(Ptr);
impl Drop for Annot {
    fn drop(&mut self) {
        unsafe { FPDFPage_CloseAnnot(self.0) }
    }
}
impl Page<'_> {
    #[cfg(test)]
    pub fn annotations(&self) -> i32 {
        unsafe { FPDFPage_GetAnnotCount(self.0) }
    }

    // One record per mark: subtype, ARGB, line width, normalized x/y pairs, note.
    fn add(&self, record: &str) -> Option<()> {
        let mut fields = record.splitn(5, '\t');
        let kind = fields.next()?.parse::<i32>().ok()?;
        let color = fields.next()?.parse::<i32>().ok()? as u32;
        let width = fields.next()?.parse::<f32>().ok()?;
        if !matches!(kind, 1 | 9 | 10 | 12 | 15) || !(0.5..=16.).contains(&width) {
            return None;
        }
        let mut coords = fields.next()?.split(',');
        let mut points = Vec::new();
        while let Some(x) = coords.next() {
            let x = x.parse::<i32>().ok()?;
            let y = coords.next()?.parse::<i32>().ok()?;
            if !(0..=10000).contains(&x) || !(0..=10000).contains(&y) || points.len() >= 16384 {
                return None;
            }
            let (mut a, mut b) = (0., 0.);
            if unsafe { FPDF_DeviceToPage(self.0, 0, 0, 10000, 10000, 0, x, y, &mut a, &mut b) }
                == 0
                || !a.is_finite()
                || !b.is_finite()
            {
                return None;
            }
            points.push([a as f32, b as f32]);
        }
        let text = fields.next()?;
        if text.contains('\0') || text.len() > 16384 {
            return None;
        }
        let [mut l, mut t] = *points.first()?;
        let (mut r, mut b) = (l, t);
        for &[x, y] in &points {
            l = l.min(x);
            r = r.max(x);
            t = t.max(y);
            b = b.min(y);
        }
        if kind == 1 {
            r = l + 18.;
            b = t - 18.;
        } else if points.len() < 2 {
            return None;
        }
        if kind == 15 {
            l -= width;
            r += width;
            t += width;
            b -= width
        }
        if r <= l || b >= t {
            return None;
        }
        unsafe {
            let raw = FPDFPage_CreateAnnot(self.0, kind);
            if raw.is_null() {
                return None;
            }
            let _handle = Annot(raw);
            if FPDFAnnot_SetRect(raw, &[l, t, r, b]) == 0
                || FPDFAnnot_SetFlags(raw, 4) == 0
                || FPDFAnnot_SetColor(
                    raw,
                    0,
                    (color >> 16) & 255,
                    (color >> 8) & 255,
                    color & 255,
                    color >> 24,
                ) == 0
            {
                return None;
            }
            if !text.is_empty() {
                let value: Vec<_> = text.encode_utf16().chain([0]).collect();
                if FPDFAnnot_SetStringValue(raw, c"Contents".as_ptr(), value.as_ptr()) == 0 {
                    return None;
                }
            }
            if kind == 15 {
                if FPDFAnnot_SetBorder(raw, 0., 0., width) == 0
                    || FPDFAnnot_AddInkStroke(raw, points.as_ptr(), points.len()) < 0
                {
                    return None;
                }
            } else if kind != 1
                && FPDFAnnot_AppendAttachmentPoints(raw, &[l, t, r, t, l, b, r, b]) == 0
            {
                return None;
            }
        }
        Some(())
    }
}

impl Document {
    pub fn export(&self, index: i32, records: &str, mut out: File) -> Option<()> {
        if records.is_empty() || records.len() > 2_000_000 || records.lines().count() > 1024 {
            return None;
        }
        let copy = Document::open(self._file.try_clone().ok()?, vec![]).ok()?;
        if unsafe {
            FPDF_GetSignatureCount(copy.raw) != 0 || FPDF_GetDocPermissions(copy.raw) & 32 == 0
        } {
            return None;
        }
        {
            let page = copy.page(index)?;
            for line in records.lines() {
                page.add(line)?;
            }
        }
        let mut dest = Writer {
            version: 1,
            block,
            file: (&raw mut out).cast(),
            failed: false,
        };
        if unsafe { FPDF_SaveAsCopy(copy.raw, &mut dest, 2) } == 0 || dest.failed {
            return None;
        }
        out.sync_all().ok()?;
        let validated = Document::open(out, vec![]).ok()?;
        if validated.count != self.count {
            return None;
        }
        validated.page(index)?;
        Some(())
    }
}

impl Document {
    pub fn allow_forms(&self) -> bool {
        unsafe extern "C" {
            fn FPDF_GetSecurityHandlerRevision(doc: Ptr) -> i32;
        }
        unsafe {
            FPDF_GetSignatureCount(self.raw) == 0
                && FPDF_GetSecurityHandlerRevision(self.raw) == -1
                && (FPDF_GetDocPermissions(self.raw) & 256) != 0
        }
    }
}
impl Document {
    pub fn printable(&self) -> bool {
        unsafe { FPDF_GetDocPermissions(self.raw) & 4 != 0 }
    }
}
