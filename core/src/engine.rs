//! PDFium 8230 C ABI. All operations run on one dedicated owner thread.
use std::{
    ffi::{CString, c_char, c_ulong, c_void},
    fs::File,
    sync::Once,
};
type Ptr = *mut c_void;
#[repr(C)]
struct Access {
    length: c_ulong,
    read: unsafe extern "C" fn(Ptr, c_ulong, *mut u8, c_ulong) -> i32,
    context: Ptr,
}

unsafe extern "C" {
    fn FPDF_InitLibrary();
    fn FPDF_LoadCustomDocument(access: *mut Access, password: *const c_char) -> Ptr;
    fn FPDF_GetLastError() -> c_ulong;
    fn FPDF_GetPageCount(doc: Ptr) -> i32;
    fn FPDF_CloseDocument(doc: Ptr);
    fn FPDF_LoadPage(doc: Ptr, index: i32) -> Ptr;
    fn FPDF_ClosePage(page: Ptr);
    fn FPDF_GetPageWidthF(page: Ptr) -> f32;
    fn FPDF_GetPageHeightF(page: Ptr) -> f32;
    fn FPDFBitmap_CreateEx(w: i32, h: i32, format: i32, pixels: Ptr, stride: i32) -> Ptr;
    fn FPDFBitmap_Destroy(bitmap: Ptr);
    fn FPDF_RenderPageBitmap(
        bitmap: Ptr,
        page: Ptr,
        x: i32,
        y: i32,
        w: i32,
        h: i32,
        rotation: i32,
        flags: i32,
    );
}

// PDFium retains the boxed File address until CloseDocument. Positional reads
// never change the file offset shared with the Android document provider.
unsafe extern "C" fn read(context: Ptr, offset: c_ulong, buf: *mut u8, len: c_ulong) -> i32 {
    if context.is_null() || buf.is_null() || len as usize > isize::MAX as usize {
        return 0;
    }
    let file = unsafe { &*context.cast::<File>() };
    let mut dest = unsafe {
        buf.write_bytes(0, len as usize);
        std::slice::from_raw_parts_mut(buf, len as usize)
    };
    #[cfg(windows)]
    let mut at = u64::from(offset);
    #[cfg(unix)]
    let mut at = offset;
    while !dest.is_empty() {
        #[cfg(windows)]
        let result = std::os::windows::fs::FileExt::seek_read(file, dest, at);
        #[cfg(unix)]
        let result = std::os::unix::fs::FileExt::read_at(file, dest, at);
        match result {
            Ok(0) => return 0,
            Ok(n) => {
                dest = &mut dest[n..];
                at += n as u64;
            }
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(_) => return 0,
        }
    }
    1
}

pub struct Document {
    raw: Ptr,
    _file: Box<File>,
    pub count: i32,
}
impl Drop for Document {
    fn drop(&mut self) {
        unsafe { FPDF_CloseDocument(self.raw) }
    }
}
pub struct Page<'a>(Ptr, std::marker::PhantomData<&'a Document>);
impl Drop for Page<'_> {
    fn drop(&mut self) {
        unsafe { FPDF_ClosePage(self.0) }
    }
}
impl Document {
    pub fn open(file: File, password: Vec<u8>) -> Result<Self, i32> {
        static INIT: Once = Once::new();
        INIT.call_once(|| unsafe { FPDF_InitLibrary() });
        let length = file.metadata().map_err(|_| 2)?.len();
        if length == 0 || length > i32::MAX as u64 {
            return Err(7);
        }
        let mut file = Box::new(file);
        let mut access = Access {
            length: length as c_ulong,
            read,
            context: (&raw mut *file).cast(),
        };
        let pass = CString::new(password).map_err(|_| 4)?;
        let raw = unsafe { FPDF_LoadCustomDocument(&mut access, pass.as_ptr()) };
        if raw.is_null() {
            return Err(unsafe { FPDF_GetLastError() as i32 }.max(1));
        }
        let doc = Self {
            raw,
            _file: file,
            count: unsafe { FPDF_GetPageCount(raw) },
        };
        if doc.count <= 0 {
            return Err(3);
        }
        Ok(doc)
    }
    pub fn page(&self, index: i32) -> Option<Page<'_>> {
        if !(0..self.count).contains(&index) {
            return None;
        }
        let page = unsafe { FPDF_LoadPage(self.raw, index) };
        if page.is_null() {
            None
        } else {
            Some(Page(page, std::marker::PhantomData))
        }
    }
}
impl Page<'_> {
    pub fn size(&self, width: i32, turn: i32) -> Option<(i32, i32)> {
        let (mut w, mut h) = unsafe {
            (
                FPDF_GetPageWidthF(self.0) as f64,
                FPDF_GetPageHeightF(self.0) as f64,
            )
        };
        if turn % 2 != 0 {
            std::mem::swap(&mut w, &mut h)
        }
        let ratio = h / w;
        if !ratio.is_finite() || ratio <= 0.0 || width <= 0 {
            return None;
        }
        let x = (width.min(8192) as f64)
            .min(8192.0 / ratio)
            .min((4194304.0 / ratio).sqrt()) as i32;
        let x = x.max(1);
        let y = ((x as f64 * ratio).round() as i32)
            .clamp(1, 8192)
            .min(4194304 / x);
        if x < 1 || y < 1 { None } else { Some((x, y)) }
    }
    pub fn render(&self, pixels: &mut [u8], w: i32, h: i32, stride: i32, turn: i32) -> bool {
        if !(1..=8192).contains(&w)
            || !(1..=8192).contains(&h)
            || !(0..4).contains(&turn)
            || stride < w * 4
            || stride as i64 * h as i64 > 16777216
            || pixels.len() < stride as usize * h as usize
        {
            return false;
        }
        pixels.fill(255);
        unsafe {
            let bitmap = FPDFBitmap_CreateEx(w, h, 4, pixels.as_mut_ptr().cast(), stride);
            if bitmap.is_null() {
                return false;
            }
            // FPDF_ANNOT | FPDF_REVERSE_BYTE_ORDER: Android RGBA_8888.
            FPDF_RenderPageBitmap(bitmap, self.0, 0, 0, w, h, turn, 0x11);
            FPDFBitmap_Destroy(bitmap);
        }
        true
    }
}
mod edit;
mod navigation;
mod search;
mod structure;
