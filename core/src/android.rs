use crate::engine::Document;
use jni_sys::{JNIEnv, jbyteArray, jobject};
use std::{
    cell::RefCell,
    collections::HashMap,
    ffi::c_void,
    fs::File,
    os::fd::BorrowedFd,
    sync::OnceLock,
    thread::{self, ThreadId},
};

#[repr(C)]
#[derive(Default)]
struct Info {
    width: u32,
    height: u32,
    stride: u32,
    format: i32,
    flags: u32,
}
unsafe extern "C" {
    fn AndroidBitmap_getInfo(env: *mut JNIEnv, obj: jobject, info: *mut Info) -> i32;
    fn AndroidBitmap_lockPixels(env: *mut JNIEnv, obj: jobject, pixels: *mut *mut c_void) -> i32;
    fn AndroidBitmap_unlockPixels(env: *mut JNIEnv, obj: jobject) -> i32;
}
thread_local! {static DOCS: RefCell<HashMap<i64,Document>>=RefCell::new(HashMap::new());}
static OWNER: OnceLock<ThreadId> = OnceLock::new();

// Kotlin holds the ParcelFileDescriptor until this call returns. Duplicate it
// here so the native session owns exactly one file even on a failed open.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_app_local_pdf_NativeReader_open(
    env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
    fd: i32,
    password: jbyteArray,
) -> i32 {
    if fd < 0 || id <= 0 || *OWNER.get_or_init(|| thread::current().id()) != thread::current().id()
    {
        return -2;
    }
    let Ok(owned) = unsafe { BorrowedFd::borrow_raw(fd) }.try_clone_to_owned() else {
        return -2;
    };
    let pass = unsafe {
        if password.is_null() {
            return -4;
        }
        let funcs = &**env;
        let n = (funcs.GetArrayLength.unwrap())(env, password);
        if !(0..=1024).contains(&n) {
            return -4;
        }
        let mut pass = vec![0u8; n as usize];
        if n > 0 {
            (funcs.GetByteArrayRegion.unwrap())(env, password, 0, n, pass.as_mut_ptr().cast());
        }
        pass
    };
    match Document::open(File::from(owned), pass) {
        Err(e) => -e,
        Ok(doc) => {
            let count = doc.count;
            DOCS.with_borrow_mut(|d| d.insert(id, doc));
            count
        }
    }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_local_pdf_NativeReader_close(
    _env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
) {
    DOCS.with_borrow_mut(|d| d.remove(&id));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_local_pdf_NativeReader_size(
    _env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
    index: i32,
    width: i32,
    turn: i32,
) -> i64 {
    DOCS.with_borrow(|docs| {
        let (x, y) = docs.get(&id)?.page(index)?.size(width, turn)?;
        Some(((x as i64) << 32) | y as i64)
    })
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_app_local_pdf_NativeReader_render(
    env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
    index: i32,
    turn: i32,
    bitmap: jobject,
) -> u8 {
    DOCS.with_borrow(|docs| {
        let page = docs.get(&id)?.page(index)?;
        let mut info = Info::default();
        // Only accept mutable, software RGBA_8888 buffers owned by the caller.
        unsafe {
            if AndroidBitmap_getInfo(env, bitmap, &mut info) != 0
                || info.format != 1
                || info.flags & (1 << 31) != 0
            {
                return None;
            }
            let len = info.stride as usize * info.height as usize;
            if len == 0 || len > 16777216 {
                return None;
            }
            let mut addr = std::ptr::null_mut();
            if AndroidBitmap_lockPixels(env, bitmap, &mut addr) != 0 {
                return None;
            }
            let ok = !addr.is_null()
                && page.render(
                    std::slice::from_raw_parts_mut(addr.cast(), len),
                    info.width as i32,
                    info.height as i32,
                    info.stride as i32,
                    turn,
                );
            Some((AndroidBitmap_unlockPixels(env, bitmap) == 0 && ok) as u8)
        }
    })
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_app_local_pdf_NativeReader_navigation(
    env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
    kind: i32,
    index: i32,
) -> jni_sys::jstring {
    let value = DOCS
        .with_borrow(|docs| docs.get(&id).map(|d| d.navigation(kind, index)))
        .unwrap_or_default();
    let text: Vec<u16> = value.encode_utf16().collect();
    unsafe { ((**env).NewString.unwrap())(env, text.as_ptr(), text.len() as i32) }
}

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_app_local_pdf_NativeReader_attachment(
    env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
    index: i32,
) -> jbyteArray {
    let Some(bytes) = DOCS.with_borrow(|docs| docs.get(&id)?.attachment(index)) else {
        return std::ptr::null_mut();
    };
    unsafe {
        let out = ((**env).NewByteArray.unwrap())(env, bytes.len() as i32);
        if !out.is_null() && !bytes.is_empty() {
            ((**env).SetByteArrayRegion.unwrap())(
                env,
                out,
                0,
                bytes.len() as i32,
                bytes.as_ptr().cast(),
            );
        }
        out
    }
}

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_app_local_pdf_NativeReader_search(
    env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
    index: i32,
    query: jni_sys::jstring,
    exact: u8,
    turn: i32,
) -> jni_sys::jintArray {
    unsafe {
        let api = &**env;
        let n = (api.GetStringLength.unwrap())(env, query);
        if !(1..=512).contains(&n) {
            return (api.NewIntArray.unwrap())(env, 0);
        }
        let mut units = vec![0u16; n as usize];
        (api.GetStringRegion.unwrap())(env, query, 0, n, units.as_mut_ptr());
        let hits = DOCS
            .with_borrow(|docs| Some(docs.get(&id)?.page(index)?.search(units, exact != 0, turn)))
            .unwrap_or_default();
        let array = (api.NewIntArray.unwrap())(env, hits.len() as i32);
        if !array.is_null() && !hits.is_empty() {
            (api.SetIntArrayRegion.unwrap())(env, array, 0, hits.len() as i32, hits.as_ptr());
        }
        array
    }
}

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_app_local_pdf_NativeReader_export(
    env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
    index: i32,
    draft: jni_sys::jstring,
    fd: i32,
) -> u8 {
    if fd < 0 {
        return 0;
    }
    unsafe {
        let api = &**env;
        let n = (api.GetStringLength.unwrap())(env, draft);
        if !(1..=2000000).contains(&n) {
            return 0;
        }
        let mut units = vec![0u16; n as usize];
        (api.GetStringRegion.unwrap())(env, draft, 0, n, units.as_mut_ptr());
        let Ok(owned) = BorrowedFd::borrow_raw(fd).try_clone_to_owned() else {
            return 0;
        };
        let records = String::from_utf16_lossy(&units);
        DOCS.with_borrow(|docs| docs.get(&id)?.export(index, &records, File::from(owned)))
            .is_some() as u8
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_app_local_pdf_NativeReader_allowForms(
    _env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
) -> u8 {
    DOCS.with_borrow(|docs| docs.get(&id).is_some_and(Document::allow_forms)) as u8
}

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_app_local_pdf_NativeReader_text(
    env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
    index: i32,
) -> jni_sys::jstring {
    let value = DOCS
        .with_borrow(|docs| docs.get(&id).map(|doc| doc.text(index)))
        .unwrap_or_default();
    let text: Vec<u16> = value.encode_utf16().collect();
    unsafe { ((**env).NewString.unwrap())(env, text.as_ptr(), text.len() as i32) }
}
#[unsafe(no_mangle)]
pub extern "system" fn Java_app_local_pdf_NativeReader_printable(
    _env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
) -> u8 {
    DOCS.with_borrow(|docs| docs.get(&id).is_some_and(Document::printable)) as u8
}

#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_app_local_pdf_NativeReader_structure(
    env: *mut JNIEnv,
    _obj: jobject,
    id: i64,
    request: jni_sys::jstring,
    fd: i32,
) -> jni_sys::jstring {
    unsafe {
        let api = &**env;
        let n = (api.GetStringLength.unwrap())(env, request);
        if !(1..=8_000_000).contains(&n) {
            return std::ptr::null_mut();
        }
        let mut buf = vec![0u16; n as usize];
        (api.GetStringRegion.unwrap())(env, request, 0, n, buf.as_mut_ptr());
        let out = if fd < 0 {
            None
        } else {
            let Ok(owned) = BorrowedFd::borrow_raw(fd).try_clone_to_owned() else {
                return std::ptr::null_mut();
            };
            Some(File::from(owned))
        };
        let result = DOCS.with_borrow(|docs| {
            docs.get(&id)
                .map(|doc| doc.structure(&String::from_utf16_lossy(&buf), out))
        });
        let msg=match result{
 Some(Ok(s))=>s,
 Some(Err(e))=>serde_json::json!({"error":match e.to_string().as_str() {
 "identity"=>"identity","limit"=>"limit","protected"=>"protected","replies"=>"replies","locked"=>"locked",_=>"unsupported"
 }}).to_string(),
 None=>return std::ptr::null_mut()
 };
        let units: Vec<_> = msg.encode_utf16().collect();
        (api.NewString.unwrap())(env, units.as_ptr(), units.len() as i32)
    }
}
