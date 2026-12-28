#[cfg(target_os = "android")]
mod android;
#[cfg(any(test, target_os = "android"))]
mod engine;

#[cfg(test)]
use engine::Document;
#[cfg(test)]
fn staged(doc: &Document, req: serde_json::Value) -> Document {
    let path = std::env::temp_dir().join(format!(
        "reader-{}-{}.pdf",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos()
    ));
    let out = std::fs::File::options()
        .read(true)
        .write(true)
        .create_new(true)
        .open(&path)
        .unwrap();
    doc.structure(&req.to_string(), Some(out.try_clone().unwrap()))
        .unwrap();
    let saved = Document::open(out, vec![]).unwrap();
    std::fs::remove_file(path).unwrap();
    saved
}
#[cfg(test)]
fn test_layers() {
    use serde_json::json;
    let d = Document::open(std::fs::File::open("fixtures/layers.pdf").unwrap(), vec![]).unwrap();
    let layers: serde_json::Value =
        serde_json::from_str(&d.structure(r#"{"op":"layers"}"#, None).unwrap()).unwrap();
    let id = layers[0]["id"].as_str().unwrap();
    let off = staged(&d, json!({"op":"layers","states":{id:false}}));
    let mut image = vec![0; 80000];
    assert!(d.page(0).unwrap().render(&mut image, 200, 100, 800, 0));
    assert_eq!(&image[40100..40104], &[255, 0, 0, 255]);
    assert!(off.page(0).unwrap().render(&mut image, 200, 100, 800, 0));
    assert_eq!(&image[40100..40104], &[255; 4]);
}
#[cfg(test)]
fn test_comments(blank: &Document, d: &Document) {
    use serde_json::{Value, json};
    let snapshot = |doc: &Document| {
        serde_json::from_str::<Value>(&doc.structure(r#"{"op":"comments"}"#, None).unwrap())
            .unwrap()
    };
    let notes = snapshot(d);
    let key = &notes["items"][0]["key"];
    let reply = staged(
        d,
        json!({"op":"reply","page":0,"key":key,"old":"批注","text":"Response"}),
    );
    let list = snapshot(&reply);
    assert_eq!(list["items"][5]["parent"], *key);
    let child = &list["items"][5]["key"];
    let edited = staged(
        &reply,
        json!({"op":"edit","page":0,"key":child,"old":"Response","text":"Revised"}),
    );
    assert!(edited.navigation(4, 0).contains("Revised"));
    let deleted = staged(
        &edited,
        json!({"op":"delete","page":0,"key":child,"old":"Revised"}),
    );
    assert_eq!(deleted.page(0).unwrap().annotations(), 5);
    let merged = staged(blank, json!({"op":"merge","data":list}));
    assert_eq!(merged.page(0).unwrap().annotations(), 6);
    let again = staged(&merged, json!({"op":"merge","data":list}));
    assert_eq!(again.page(0).unwrap().annotations(), 6);
}
#[cfg(test)]
mod tests {
    use super::engine::*;
    use std::fs::File;
    fn fixture(name: &str) -> File {
        File::open(format!("fixtures/{name}.pdf")).unwrap()
    }
    #[test]
    fn pdfium_integration() {
        let long = Document::open(fixture("long"), vec![]).unwrap();
        assert_eq!(long.count, 1001);
        for i in [0, 500, 1000] {
            assert!(
                long.page(i)
                    .unwrap()
                    .render(&mut vec![0; 80000], 200, 100, 800, 0)
            );
        }
        if std::env::var_os("READER_SPARSE_TEST").is_some() {
            large_offsets();
        }
        super::test_layers();
        let nav = Document::open(fixture("navigation"), vec![]).unwrap();
        assert_eq!(nav.navigation(0, 0), "1\tChapter Two\n");
        assert!(nav.navigation(1, 0).contains("1\t第 2 页"));
        assert!(nav.navigation(10, 0).contains("1\t0,8500,3333,10000\t"));
        assert!(nav.navigation(1, 0).contains("-1\thttps://example.org/"));
        assert_eq!(nav.navigation(2, 0), "0\thello.txt\n");
        assert_eq!(nav.attachment(0).unwrap(), b"Local PDF");
        assert!(nav.attachment(1).is_none());
        assert!(nav.text(0).contains("Reader reader"));
        let text = nav.page(0).unwrap();
        let query = || "reader".encode_utf16().collect();
        let hits = text.search(query(), false, 0);
        assert_eq!(hits.len(), 10);
        assert_eq!(hits[0], 1);
        assert!(hits[1] < hits[3] && hits[2] < hits[4]);
        assert_eq!(text.search(query(), true, 1).len(), 5);
        assert!(text.search(vec![], false, 0).is_empty());
        let d = Document::open(fixture("colors"), vec![]).unwrap();
        assert_eq!(d.count, 2);
        assert!(d.allow_forms());
        assert!(d.printable());
        let output = std::env::temp_dir().join(format!("reader-{}-edited.pdf", std::process::id()));
        let out = File::options()
            .create_new(true)
            .read(true)
            .write(true)
            .open(&output)
            .unwrap();
        let draft = "1\t-65536\t2\t100,100\t批注\n9\t-256\t3\t500,500,2200,3000\t\n15\t-16776961\t3\t500,500,7500,3000\t\n10\t-65536\t3\t500,500,2200,3000\t\n12\t-65536\t3\t500,500,2200,3000\t";
        let result = d.export(0, draft, out);
        if result.is_some() {
            let saved = Document::open(File::open(&output).unwrap(), vec![]).unwrap();
            assert_eq!(saved.page(0).unwrap().annotations(), 5);
            super::test_comments(&d, &saved);
            assert!(saved.navigation(4, 0).contains("批注"));
            let mut rgba = vec![0; 80000];
            assert!(saved.page(0).unwrap().render(&mut rgba, 200, 100, 800, 0));
            assert!(
                rgba.as_chunks::<4>()
                    .0
                    .iter()
                    .any(|c| c[2] > 200 && c[0] < 100)
            );
            assert_eq!(d.page(0).unwrap().annotations(), 0);
        }
        std::fs::remove_file(output).unwrap();
        assert!(result.is_some());
        assert!(d.page(-1).is_none() && d.page(2).is_none());
        let mut pixels = vec![0; 80000];
        for i in 0..20 {
            let p = d.page(i % 2).unwrap();
            assert_eq!(p.size(200, 0), Some((200, 100)));
            assert_eq!(p.size(200, 1), Some((200, 400)));
            assert_eq!(p.size(0, 0), None);
            let (w, h) = p.size(i32::MAX, 0).unwrap();
            assert!(w * h <= 4194304);
            assert!(!p.render(&mut pixels[..10], 200, 100, 800, 0));
            assert!(p.render(&mut pixels, 200, 100, 800, 0));
            assert_eq!(
                &pixels[40100..40104],
                if i % 2 == 0 {
                    &[255, 0, 0, 255]
                } else {
                    &[0, 0, 255, 255]
                }
            );
            assert_eq!(&pixels[40700..40704], &[255; 4]);
            assert!(p.render(&mut pixels, 100, 200, 400, 1));
            assert_eq!(&pixels[60100..60104], &[255; 4]);
        }
        assert!(matches!(
            Document::open(fixture("locked"), b"bad".to_vec()),
            Err(4)
        ));
        assert_eq!(
            Document::open(fixture("locked"), b"sample-password".to_vec())
                .unwrap()
                .count,
            2
        );
        assert!(Document::open(File::open("Cargo.toml").unwrap(), vec![]).is_err());
    }
    fn large_offsets() {
        use std::io::{Seek, SeekFrom, Write};
        let bytes = include_bytes!("../fixtures/colors.pdf");
        let split = bytes.windows(5).position(|v| v == b"xref\n").unwrap();
        let trailer = std::str::from_utf8(&bytes[split..]).unwrap();
        let path = std::env::temp_dir().join(format!("reader-{}-sparse.pdf", std::process::id()));
        for size in [100_000_000, 500_000_000, 1_000_000_000] {
            let mut f = File::options()
                .read(true)
                .write(true)
                .create_new(true)
                .open(&path)
                .unwrap();
            assert!(
                std::process::Command::new("fsutil.exe")
                    .args(["sparse", "setflag"])
                    .arg(&path)
                    .status()
                    .unwrap()
                    .success()
            );
            f.write_all(&bytes[..split]).unwrap();
            let offset = size - 1024;
            f.seek(SeekFrom::Start(offset)).unwrap();
            let tail = trailer.replace(
                &format!("startxref\n{split}"),
                &format!("startxref\n{offset}"),
            );
            f.write_all(tail.as_bytes()).unwrap();
            f.set_len(size).unwrap();
            let d = Document::open(f, vec![]).unwrap();
            assert_eq!(d.count, 2);
            let mut pixels = vec![0; 80000];
            assert!(d.page(1).unwrap().render(&mut pixels, 200, 100, 800, 0));
            assert_eq!(&pixels[40100..40104], &[0, 0, 255, 255]);
            drop(d);
            std::fs::remove_file(&path).unwrap();
        }
    }
}
