fn main() {
    let dir = match std::env::var("CARGO_CFG_TARGET_OS").unwrap().as_str() {
        "android" => "android-arm64",
        "windows" => "win-x64",
        _ => panic!("Use the Android arm64 target or Windows x64 host tests"),
    };
    let lib = std::path::PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../vendor/pdfium")
        .join(dir)
        .join("lib");
    println!("cargo:rustc-link-search=native={}", lib.display());
    println!("cargo:rerun-if-changed={}", lib.display());
    if dir == "win-x64" {
        println!("cargo:rustc-link-lib=dylib=pdfium.dll");
    } else {
        println!("cargo:rustc-link-lib=dylib=pdfium");
        println!("cargo:rustc-link-lib=dylib=jnigraphics");
    }
}
