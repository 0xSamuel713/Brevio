//! Structural operations are opt-in. PDFium remains the renderer and validates every output.
use super::Document;
use lopdf::{
    Dictionary, Document as Pdf, Object as Obj, ObjectId, decode_text_string, dictionary,
    text_string,
};
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use std::{
    collections::{HashMap, HashSet},
    fs::File,
    io::{Read, Seek},
};

type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;
fn objects(pdf: &Pdf, d: &Dictionary, key: &[u8]) -> Vec<Obj> {
    d.get_deref(key, pdf)
        .and_then(Obj::as_array)
        .cloned()
        .unwrap_or_default()
}
fn field(d: &Dictionary, k: &[u8]) -> String {
    d.get(k).and_then(decode_text_string).unwrap_or_default()
}
fn reference(o: &Obj) -> Option<ObjectId> {
    o.as_reference().ok()
}
fn id_text(id: ObjectId) -> String {
    format!("{}:{}", id.0, id.1)
}
fn options(pdf: &mut Pdf, request: &Value) -> Result<Value> {
    let Ok(properties) = pdf.catalog()?.get_deref(b"OCProperties", pdf) else {
        return Ok(json!([]));
    };
    let mut props = properties.as_dict()?.clone();
    let mut cfg = props.get_deref(b"D", pdf)?.as_dict()?.clone();
    let default_off = cfg.get(b"BaseState").and_then(Obj::as_name).ok() == Some(b"OFF");
    let on = objects(pdf, &cfg, b"ON");
    let off = objects(pdf, &cfg, b"OFF");
    let locked = objects(pdf, &cfg, b"Locked");
    let mut list = vec![];
    let mut enabled = vec![];
    let mut disabled = vec![];
    let changes = request["states"].as_object();
    for item in objects(pdf, &props, b"OCGs") {
        let Some(id) = reference(&item) else { continue };
        let group = pdf.get_object(id)?.as_dict()?;
        let key = id_text(id);
        let current = on.contains(&item) || (!default_off && !off.contains(&item));
        let fixed = locked.contains(&item);
        let visible = if fixed {
            current
        } else {
            changes
                .and_then(|s| s.get(&key))
                .and_then(Value::as_bool)
                .unwrap_or(current)
        };
        list.push(json!({"id":key,"label":field(group,b"Name"),"visible":visible,"locked":fixed}));
        if visible {
            enabled.push(item)
        } else {
            disabled.push(item)
        }
    }
    if changes.is_some() {
        cfg.set("BaseState", Obj::Name(b"OFF".to_vec()));
        cfg.set("ON", enabled);
        cfg.set("OFF", disabled);
        // Do not allow automatic view-state rules to override manual preview.
        cfg.remove(b"AS");
        props.set("D", cfg);
        pdf.catalog_mut()?.set("OCProperties", props);
    }
    Ok(json!(list))
}

fn markup(d: &Dictionary) -> Option<&str> {
    let t = std::str::from_utf8(d.get(b"Subtype").ok()?.as_name().ok()?).ok()?;
    matches!(
        t,
        "Text" | "Highlight" | "Underline" | "StrikeOut" | "Squiggly" | "Ink" | "FreeText"
    )
    .then_some(t)
}
fn floats(obj: &Obj) -> Option<Value> {
    let a = obj.as_array().ok()?;
    if a.len() > 32768 {
        return None;
    }
    Some(json!(
        a.iter()
            .map(|v| v.as_float().ok())
            .collect::<Option<Vec<_>>>()?
    ))
}
fn snapshot(pdf: &Pdf) -> Result<Value> {
    let mut notes = vec![];
    let mut digest = Sha256::new();
    let mut images = HashMap::new();
    for (n, id) in pdf.get_pages() {
        let page = pdf.get_object(id)?.as_dict()?;
        digest.update(n.to_le_bytes());
        for key in [b"MediaBox".as_slice(), b"CropBox", b"Rotate"] {
            if let Ok(v) = page.get_deref(key, pdf) {
                digest.update(
                    format!(
                        "{:?}",
                        floats(v).unwrap_or_else(|| json!(v.as_float().ok()))
                    )
                    .as_bytes(),
                )
            }
        }
        for stream in pdf.get_page_contents(id) {
            let data = pdf
                .get_object(stream)?
                .as_stream()?
                .get_plain_content_with_limit(16 * 1024 * 1024)?;
            digest.update((data.len() as u64).to_le_bytes());
            digest.update(data);
        }
        // Scanned pages often have identical drawing operators but different image data.
        for image in pdf.get_page_images(id)? {
            let hash = images
                .entry(image.id)
                .or_insert_with(|| Sha256::digest(image.content));
            digest.update(image.width.to_le_bytes());
            digest.update(image.height.to_le_bytes());
            digest.update(hash.as_slice());
        }
        for (pos, object) in objects(pdf, page, b"Annots").iter().enumerate() {
            let (objid, body) = pdf.dereference(object)?;
            let d = body.as_dict()?;
            let Some(kind) = markup(d) else { continue };
            let Some(rect) = d.get(b"Rect").ok().and_then(floats) else {
                continue;
            };
            let key = objid
                .map(id_text)
                .unwrap_or_else(|| format!("inline:{n}:{pos}"));
            let parent = d.get(b"IRT").ok().and_then(reference).map(id_text);
            let mut item = json!({"page":n-1,"key":key,"kind":kind,"text":field(d,b"Contents"),"parent":parent,
                "locked":d.get(b"F").and_then(Obj::as_i64).unwrap_or(0)&(64|128|512)!=0,
                "Rect":rect,"name":field(d,b"NM"),"author":field(d,b"T")});
            for key in ["C", "QuadPoints", "Border"] {
                if let Some(v) = d.get(key.as_bytes()).ok().and_then(floats) {
                    item[key] = v
                }
            }
            if let Ok(ink) = d.get(b"InkList").and_then(Obj::as_array) {
                item["InkList"] = json!(ink.iter().filter_map(floats).collect::<Vec<_>>());
            }
            if let Ok(alpha) = d.get(b"CA").and_then(Obj::as_float) {
                item["CA"] = json!(alpha)
            }
            if let Ok(width) = d
                .get_deref(b"BS", pdf)
                .and_then(Obj::as_dict)
                .and_then(|bs| bs.get(b"W"))
                .and_then(Obj::as_float)
            {
                item["width"] = json!(width)
            }
            notes.push(item);
            if notes.len() > 20000 {
                return Err("limit".into());
            }
        }
    }
    Ok(json!({"version":1,"identity":digest.finalize().as_slice(),"items":notes}))
}
fn update(pdf: &mut Pdf, req: &Value) -> Result<()> {
    let page = req["page"].as_u64().ok_or("page")? as u32 + 1;
    let id = *pdf.get_pages().get(&page).ok_or("page")?;
    let mut refs = objects(pdf, pdf.get_object(id)?.as_dict()?, b"Annots");
    let key = req["key"].as_str().ok_or("key")?;
    let pos = refs
        .iter()
        .enumerate()
        .position(|(i, o)| {
            reference(o)
                .map(id_text)
                .unwrap_or_else(|| format!("inline:{page}:{i}"))
                == key
        })
        .ok_or("missing")?;
    let mut original = pdf.dereference(&refs[pos])?.1.as_dict()?.clone();
    markup(&original).ok_or("unsupported")?;
    if original.get(b"F").and_then(Obj::as_i64).unwrap_or(0) & (64 | 128 | 512) != 0 {
        return Err("locked".into());
    }
    if field(&original, b"Contents") != req["old"].as_str().ok_or("old")? {
        return Err("changed".into());
    }
    let target = reference(&refs[pos]).unwrap_or_else(|| pdf.add_object(original.clone()));
    refs[pos] = target.into();
    let text = req["text"].as_str().unwrap_or("").trim();
    if text.len() > 16384 || text.contains('\0') {
        return Err("text".into());
    }
    match req["op"].as_str() {
        Some("delete") => {
            for r in &refs {
                if pdf
                    .dereference(r)?
                    .1
                    .as_dict()?
                    .get(b"IRT")
                    .ok()
                    .and_then(reference)
                    == Some(target)
                {
                    return Err("replies".into());
                }
            }
            let popup = original.get(b"Popup").ok().and_then(reference);
            refs.remove(pos);
            if let Some(pop) = popup {
                refs.retain(|r| reference(r) != Some(pop));
                pdf.objects.remove(&pop);
            }
            pdf.objects.remove(&target);
        }
        Some("edit") if !text.is_empty() => {
            original.set("Contents", text_string(text));
            original.remove(b"RC");
            if markup(&original) == Some("FreeText") {
                original.remove(b"AP");
            }
            pdf.objects.insert(target, original.into());
        }
        Some("reply") if !text.is_empty() => {
            let rect = original.get(b"Rect")?.clone();
            let note = dictionary! {"Type"=>"Annot","Subtype"=>"Text","Rect"=>rect,"Contents"=>text_string(text),
            "IRT"=>target,"RT"=>"R","P"=>id,"F"=>4};
            refs.push(pdf.add_object(note).into());
        }
        _ => return Err("operation".into()),
    }
    pdf.get_object_mut(id)?.as_dict_mut()?.set("Annots", refs);
    Ok(())
}

fn numbers(v: &Value) -> Result<Vec<Obj>> {
    let a = v.as_array().ok_or("array")?;
    if a.len() > 32768 {
        return Err("limit".into());
    }
    a.iter()
        .map(|n| {
            n.as_f64()
                .filter(|x| x.abs() <= 1e7)
                .map(Obj::Real)
                .ok_or_else(|| "number".into())
        })
        .collect()
}
fn merge(pdf: &mut Pdf, data: &Value) -> Result<usize> {
    let local = snapshot(pdf)?;
    if data["version"] != 1 || local["identity"] != data["identity"] {
        return Err("identity".into());
    }
    let pages = pdf.get_pages();
    let mut seen = HashMap::new();
    let mut mappings = HashMap::new();
    let mut pending = vec![];
    let mut changed = HashSet::new();
    // Android JSONObject serializes e.g. 12.0 as 12. Compare PDF coordinates
    // numerically so repeated imports are idempotent across the JNI boundary.
    let fingerprint = |v: &Value| {
        let coords = |a: &Value| {
            a.as_array()
                .into_iter()
                .flatten()
                .filter_map(|n| n.as_f64())
                .map(|f| (f * 1000.).round() as i64)
                .collect::<Vec<_>>()
        };
        let strokes = v["InkList"]
            .as_array()
            .into_iter()
            .flatten()
            .map(coords)
            .collect::<Vec<_>>();
        format!(
            "{}:{}:{:?}:{}:{:?}:{:?}:{}:{:?}:{:?}:{:?}:{:?}",
            v["page"],
            v["kind"],
            coords(&v["Rect"]),
            v["text"],
            strokes,
            coords(&v["QuadPoints"]),
            v["author"],
            coords(&v["C"]),
            coords(&v["Border"]),
            v["width"].as_f64().map(|w| (1000. * w).round() as i64),
            (v["CA"].as_f64().unwrap_or(1.) * 1000.).round() as i64
        )
    };
    for entry in local["items"].as_array().ok_or("local")? {
        let Some((a, b)) = entry["key"].as_str().and_then(|s| s.split_once(':')) else {
            continue;
        };
        if let (Ok(num), Ok(gen_num)) = (a.parse::<u32>(), b.parse::<u16>()) {
            seen.insert(fingerprint(entry), (num, gen_num));
        }
    }
    let items = data["items"].as_array().ok_or("items")?;
    if items.len() > 20000 {
        return Err("limit".into());
    }
    let mut added = 0;
    for entry in items {
        let key = entry["key"].as_str().ok_or("key")?;
        let fp = fingerprint(entry);
        if let Some(&id) = seen.get(&fp) {
            mappings.insert(key, id);
            continue;
        }
        let number = entry["page"]
            .as_u64()
            .filter(|&i| i < pages.len() as u64)
            .ok_or("page")? as u32
            + 1;
        let page = pages[&number];
        let kind = entry["kind"].as_str().ok_or("kind")?;
        let rect = numbers(&entry["Rect"])?;
        if rect.len() != 4 {
            return Err("geometry".into());
        }
        let mut d = dictionary! {"Type"=>"Annot","Subtype"=>Obj::Name(kind.as_bytes().to_vec()),"Rect"=>rect,"P"=>page,"F"=>4};
        markup(&d).ok_or("unsupported")?;
        for (key, name) in [("text", "Contents"), ("author", "T"), ("name", "NM")] {
            if let Some(value) = entry[key].as_str().filter(|s| !s.is_empty()) {
                d.set(name, text_string(value));
            }
        }
        for k in ["QuadPoints", "C", "Border"] {
            if !entry[k].is_null() {
                d.set(k, numbers(&entry[k])?)
            }
        }
        if let Some(a) = entry["CA"].as_f64() {
            d.set("CA", Obj::Real(a.clamp(0., 1.)))
        }
        if let Some(w) = entry["width"].as_f64() {
            d.set("BS", dictionary! {"W"=>Obj::Real(w.clamp(0.,200.))})
        }
        if let Some(lines) = entry["InkList"].as_array() {
            let strokes = lines
                .iter()
                .map(|line| numbers(line).map(Obj::Array))
                .collect::<Result<Vec<_>>>()?;
            d.set("InkList", strokes);
        }
        let id = pdf.add_object(d);
        if let Some(parent) = entry["parent"].as_str() {
            pending.push((id, parent))
        }
        mappings.insert(key, id);
        seen.insert(fp, id);
        if changed.insert(page) {
            let refs = objects(pdf, pdf.get_object(page)?.as_dict()?, b"Annots");
            pdf.get_object_mut(page)?.as_dict_mut()?.set("Annots", refs);
        }
        pdf.get_object_mut(page)?
            .as_dict_mut()?
            .get_mut(b"Annots")?
            .as_array_mut()?
            .push(id.into());
        added += 1;
    }
    for (id, parent) in pending {
        if let Some(&p) = mappings.get(parent).filter(|&&p| p != id) {
            let d = pdf.get_object_mut(id)?.as_dict_mut()?;
            d.set("IRT", p);
            d.set("RT", Obj::Name(b"R".to_vec()));
        }
    }
    Ok(added)
}

// Clear a copy only. Follow the AcroForm field tree, inheriting field type and
// flags. Widget children share their value with the field but own their appearance.
fn clear_form(pdf: &mut Pdf) -> Result<Value> {
    let form = pdf.catalog()?.get_deref(b"AcroForm", pdf)?.as_dict()?;
    if form.has(b"XFA") {
        return Err("unsupported".into());
    }
    let fields = form.get_deref(b"Fields", pdf)?.as_array()?;
    let mut pending = Vec::new();
    for field in fields {
        pending.push((field.as_reference()?, Vec::<u8>::new(), 0i64));
    }
    let mut seen = HashSet::new();
    let mut changed = 0;
    while let Some((id, inherited, flags)) = pending.pop() {
        if !seen.insert(id) || seen.len() > 50000 {
            return Err("unsupported".into());
        }
        let d = pdf.get_dictionary(id)?;
        let kind = d
            .get_deref(b"FT", pdf)
            .and_then(Obj::as_name)
            .map(|v| v.to_vec())
            .unwrap_or(inherited);
        let flags = d
            .get_deref(b"Ff", pdf)
            .and_then(Obj::as_i64)
            .unwrap_or(flags);
        if flags & 1 != 0 || kind == b"Sig" {
            continue;
        }
        let children = objects(pdf, d, b"Kids");
        for child in &children {
            pending.push((child.as_reference()?, kind.clone(), flags));
        }
        let widget = d.get(b"Subtype").and_then(Obj::as_name).ok() == Some(b"Widget");
        let field = d.has(b"T") || d.has(b"V") || d.has(b"FT");
        let d = pdf.get_object_mut(id)?.as_dict_mut()?;
        match kind.as_slice() {
            b"Tx" | b"Ch" => {
                if field {
                    if kind == b"Tx" {
                        d.set("V", text_string(""));
                    } else {
                        d.remove(b"V");
                    }
                    d.remove(b"I");
                    d.remove(b"TI");
                    d.remove(b"RV");
                }
                if widget {
                    d.remove(b"AP");
                }
            }
            b"Btn" if flags & (1 << 16) == 0 => {
                if field {
                    d.set("V", Obj::Name(b"Off".to_vec()));
                }
                if widget {
                    d.set("AS", Obj::Name(b"Off".to_vec()));
                }
            }
            _ => continue,
        }
        if field {
            changed += 1;
        }
    }
    if changed == 0 {
        return Err("unsupported".into());
    }
    pdf.prune_objects();
    Ok(json!({"cleared":changed}))
}

impl Document {
    pub fn structure(&self, request: &str, mut output: Option<File>) -> Result<String> {
        let req: Value = serde_json::from_str(request)?;
        let op = req["op"].as_str().ok_or("operation")?;
        if self._file.metadata()?.len() > 96 * 1024 * 1024 {
            return Err("limit".into());
        }
        let mut input = self._file.try_clone()?;
        input.rewind()?;
        let mut buf = Vec::new();
        input.take(96 * 1024 * 1024 + 1).read_to_end(&mut buf)?;
        let mut pdf = Pdf::load_mem(&buf)?;
        drop(buf);
        if pdf.is_encrypted() || pdf.trailer.has(b"Encrypt") {
            return Err("protected".into());
        }
        let response = match op {
            "layers" => options(&mut pdf, &req)?,
            "comments" => snapshot(&pdf)?,
            "clear_form" if output.is_some() && self.allow_forms() => clear_form(&mut pdf)?,
            "merge" if output.is_some() && self.allow_forms() => {
                json!({"added":merge(&mut pdf,&req["data"])?})
            }
            "reply" | "edit" | "delete" if output.is_some() && self.allow_forms() => {
                update(&mut pdf, &req)?;
                json!({"ok":true})
            }
            _ => return Err("protected".into()),
        };
        if let Some(ref mut out) = output {
            pdf.save_to(out)?;
            out.sync_all()?;
            let check = Document::open(out.try_clone()?, vec![]).map_err(|_| "validation")?;
            if check.count != self.count {
                return Err("validation".into());
            }
        }
        let result = response.to_string();
        if result.len() > 8_000_000 {
            return Err("limit".into());
        }
        Ok(result)
    }
}

#[test]
fn distinguish_scans_with_identical_operators() {
    let scan = |pixel: u8| {
        let mut doc = Pdf::with_version("1.7");
        let pages = doc.new_object_id();
        let image=doc.add_object(lopdf::Stream::new(dictionary!{
            "Type"=>"XObject","Subtype"=>"Image","Width"=>1,"Height"=>1,"ColorSpace"=>"DeviceGray","BitsPerComponent"=>8
        },vec![pixel]));
        let content = doc.add_object(lopdf::Stream::new(dictionary! {}, b"/Im Do".to_vec()));
        let page = doc.add_object(dictionary! {
            "Type"=>"Page","Parent"=>pages,"Contents"=>content,
            "Resources"=>dictionary!{"XObject"=>dictionary!{"Im"=>image}}
        });
        doc.objects.insert(
            pages,
            dictionary! {"Type"=>"Pages","Kids"=>vec![page.into()],"Count"=>1}.into(),
        );
        let root = doc.add_object(dictionary! {"Type"=>"Catalog","Pages"=>pages});
        doc.trailer.set("Root", root);
        snapshot(&doc).unwrap()["identity"].clone()
    };
    assert_ne!(scan(0), scan(255));
}
