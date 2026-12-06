#!/usr/bin/env python3
"""Read-only EOD provider comparison harness. Python standard library only."""
from __future__ import annotations
import argparse, csv, json, os, sys, time
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

FIELDS = ["instrument_id","provider","provider_symbol","date","open","high","low","close","volume","currency","mic","price_basis","received_at"]

def request_json(url: str):
    request = Request(url, headers={"User-Agent":"AportIQ-provider-poc/0.1"})
    try:
        with urlopen(request, timeout=30) as response:
            payload = response.read()
    except HTTPError as exc:
        raise RuntimeError(f"HTTP_{exc.code}") from None
    except (TimeoutError, URLError) as exc:
        raise RuntimeError(f"NETWORK_{type(exc).__name__}") from None
    try:
        return json.loads(payload)
    except json.JSONDecodeError:
        raise RuntimeError("INVALID_JSON_RESPONSE") from None

def fetch_eodhd(row, start, end, token):
    symbol = row["eodhd_symbol"].strip()
    if not symbol: raise RuntimeError("MAPPING_NOT_CONFIGURED")
    query = urlencode({"api_token":token,"fmt":"json","period":"d","from":start,"to":end})
    payload = request_json(f"https://eodhd.com/api/eod/{symbol}?{query}")
    if not isinstance(payload, list): raise RuntimeError("UNEXPECTED_RESPONSE_SHAPE")
    return payload, {}, symbol

def fetch_twelve(row, start, end, token):
    symbol = row["twelve_symbol"].strip()
    if not symbol: raise RuntimeError("MAPPING_NOT_CONFIGURED")
    params = {"symbol":symbol,"interval":"1day","start_date":start,"end_date":end,
              "outputsize":5000,"adjust":"none","apikey":token}
    if row.get("twelve_exchange","").strip(): params["exchange"] = row["twelve_exchange"].strip()
    if row.get("twelve_mic","").strip(): params["mic_code"] = row["twelve_mic"].strip()
    payload = request_json("https://api.twelvedata.com/time_series?"+urlencode(params))
    if not isinstance(payload,dict) or payload.get("status")=="error" or "values" not in payload:
        code = payload.get("code","UNKNOWN") if isinstance(payload,dict) else "UNKNOWN"
        raise RuntimeError(f"PROVIDER_ERROR_{code}")
    return payload["values"], payload.get("meta",{}), symbol

def normalize(provider, symbol, instrument_id, records, meta, received):
    rows=[]
    for item in records:
        date=item.get("date") or item.get("datetime")
        if not date: continue
        rows.append({"instrument_id":instrument_id,"provider":provider,"provider_symbol":symbol,
          "date":date[:10],"open":item.get("open",""),"high":item.get("high",""),
          "low":item.get("low",""),"close":item.get("close",""),"volume":item.get("volume",""),
          "currency":meta.get("currency",""),"mic":meta.get("mic_code",""),
          "price_basis":"RAW","received_at":received})
    return rows

def quality(rows, expected_currency, expected_mic):
    dates=[r["date"] for r in rows]
    duplicates=len(dates)-len(set(dates)); invalid=0
    for row in rows:
        try:
            o,h,l,c=(float(row[k]) for k in ("open","high","low","close"))
            if min(o,h,l,c)<=0 or h<max(o,l,c) or l>min(o,h,c): invalid+=1
        except (TypeError,ValueError): invalid+=1
    currencies=sorted({r["currency"] for r in rows if r["currency"]})
    mics=sorted({r["mic"] for r in rows if r["mic"]})
    return {"bars":len(rows),"first_date":min(dates) if dates else "",
      "last_date":max(dates) if dates else "","duplicate_dates":duplicates,"invalid_ohlc":invalid,
      "returned_currencies":"|".join(currencies),
      "currency_match":"UNVERIFIED" if expected_currency and not currencies else (not expected_currency or expected_currency in currencies),
      "returned_mics":"|".join(mics),"mic_match":"UNVERIFIED" if expected_mic and not mics else (not expected_mic or expected_mic in mics)}


def compare_bars(all_bars, universe):
    by_key = {}
    for bar in all_bars:
        by_key.setdefault((bar["instrument_id"], bar["provider"]), {})[bar["date"]] = bar
    comparisons = []
    for instrument in universe:
        instrument_id = instrument["instrument_id"]
        eodhd = by_key.get((instrument_id, "EODHD"), {})
        twelve = by_key.get((instrument_id, "TWELVE_DATA"), {})
        for date in sorted(set(eodhd) & set(twelve)):
            left, right = eodhd[date], twelve[date]
            expected_currency = instrument.get("currency", "")
            expected_mic = instrument.get("mic", "")
            # Validate any provider-supplied metadata symmetrically. EODHD's
            # endpoint may omit these fields; an absent value is not proof of a
            # mismatch, while an explicit contradiction must never be compared.
            if expected_currency and left.get("currency") and left.get("currency") != expected_currency:
                continue
            if expected_currency and right.get("currency") != expected_currency:
                continue
            if expected_mic and left.get("mic") and left.get("mic") != expected_mic:
                continue
            if expected_mic and right.get("mic") != expected_mic:
                continue
            try:
                eodhd_close, twelve_close = float(left["close"]), float(right["close"])
                if eodhd_close <= 0 or twelve_close <= 0:
                    continue
            except (TypeError, ValueError):
                continue
            difference = abs(eodhd_close - twelve_close)
            comparisons.append({
                "instrument_id": instrument_id, "date": date,
                "currency": expected_currency, "mic": expected_mic,
                "eodhd_close": left["close"], "twelve_data_close": right["close"],
                "absolute_difference": f"{difference:.10f}",
                "absolute_difference_pct_of_eodhd": f"{difference / eodhd_close * 100:.6f}",
            })
    return comparisons

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--universe",required=True,type=Path)
    parser.add_argument("--from",dest="start",required=True)
    parser.add_argument("--to",dest="end",required=True)
    parser.add_argument("--out",required=True,type=Path)
    args=parser.parse_args()
    for value in (args.start,args.end): datetime.strptime(value,"%Y-%m-%d")
    if args.start>args.end: parser.error("--from must be on or before --to")
    tokens={"EODHD":os.getenv("EODHD_API_TOKEN",""),"TWELVE_DATA":os.getenv("TWELVE_DATA_API_KEY","")}
    enabled=[]
    with args.universe.open(newline="",encoding="utf-8") as handle:
        enabled=[r for r in csv.DictReader(handle) if r.get("enabled","").lower()=="true"]
    if not enabled:
        print("No enabled mappings. Verify universe.csv first.",file=sys.stderr); return 2
    missing=[name for name,value in tokens.items() if not value]
    if missing:
        print("Missing API key environment variables for: "+", ".join(missing),file=sys.stderr); return 2
    args.out.mkdir(parents=True,exist_ok=True); all_bars=[]; summaries=[]
    for row in enabled:
        for provider,fetch in (("EODHD",fetch_eodhd),("TWELVE_DATA",fetch_twelve)):
            started=datetime.now(timezone.utc).isoformat()
            try:
                records,meta,symbol=fetch(row,args.start,args.end,tokens[provider])
                received=datetime.now(timezone.utc).isoformat()
                normalized=normalize(provider,symbol,row["instrument_id"],records,meta,received)
                all_bars.extend(normalized)
                summaries.append({"instrument_id":row["instrument_id"],"provider":provider,
                  "status":"OK" if normalized else "EMPTY_DATA","provider_symbol":symbol,
                  **quality(normalized,row.get("currency",""),row.get("mic","")),
                  "provider_exchange":meta.get("exchange",""),"request_started_at":started,
                  "received_at":received,"error":""})
            except Exception as exc:
                summaries.append({"instrument_id":row["instrument_id"],"provider":provider,
                  "status":"ERROR","provider_symbol":row.get("eodhd_symbol" if provider=="EODHD" else "twelve_symbol",""),
                  "bars":0,"first_date":"","last_date":"","duplicate_dates":"","invalid_ohlc":"",
                  "returned_currencies":"","currency_match":"","returned_mics":"","mic_match":"",
                  "provider_exchange":"","request_started_at":started,
                  "received_at":datetime.now(timezone.utc).isoformat(),"error":str(exc)})
            time.sleep(0.25)
    with (args.out/"bars.csv").open("w",newline="",encoding="utf-8") as handle:
        writer=csv.DictWriter(handle,fieldnames=FIELDS); writer.writeheader(); writer.writerows(all_bars)
    columns=list(dict.fromkeys(k for row in summaries for k in row))
    with (args.out/"summary.csv").open("w",newline="",encoding="utf-8") as handle:
        writer=csv.DictWriter(handle,fieldnames=columns); writer.writeheader(); writer.writerows(summaries)
    comparisons=compare_bars(all_bars,enabled)
    compare_columns=["instrument_id","date","currency","mic","eodhd_close","twelve_data_close",
                     "absolute_difference","absolute_difference_pct_of_eodhd"]
    with (args.out/"comparison.csv").open("w",newline="",encoding="utf-8") as handle:
        writer=csv.DictWriter(handle,fieldnames=compare_columns); writer.writeheader(); writer.writerows(comparisons)
    print(f"Wrote {len(all_bars)} bars, {len(summaries)} provider results and {len(comparisons)} matched dates to {args.out}")
    return 0 if all(row["status"]=="OK" for row in summaries) else 1

if __name__=="__main__": raise SystemExit(main())
