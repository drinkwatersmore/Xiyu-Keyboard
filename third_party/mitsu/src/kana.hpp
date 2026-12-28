#pragma once
#include "core.hpp"
namespace mitsu {
inline const std::unordered_map<string,string>& syllables(){
    static const auto table=[]{
        std::unordered_map<string,string> a;
        auto row=[&](string key,SV text,SV vowels="aiueo"){
            for(size_t i=0;i<vowels.size();i++)a[key+vowels[i]]=text.substr(i*3,3);
        };
        row("","あいうえお");row("k","かきくけこ");row("s","さしすせそ");
        row("t","たちつてと");row("n","なにぬねの");row("h","はひふへほ");
        row("m","まみむめも");row("r","らりるれろ");row("y","やゆよ","auo");
        row("g","がぎぐげご");row("z","ざじずぜぞ");
        row("d","だぢづでど");row("b","ばびぶべぼ");row("p","ぱぴぷぺぽ");
        row("x","ぁぃぅぇぉ");row("l","ぁぃぅぇぉ");row("xy","ゃゅょ","auo");row("ly","ゃゅょ","auo");
        for(auto [k,v]:std::unordered_map<string,string>{{"ky","き"},{"gy","ぎ"},{"sh","し"},{"sy","し"},{"ch","ち"},{"cy","ち"},{"ty","ち"},{"ny","に"},{"hy","ひ"},{"my","み"},{"ry","り"},{"jy","じ"},{"j","じ"},{"zy","じ"},{"py","ぴ"},{"by","び"},{"dy","ぢ"},{"fy","ふ"}}){
            for(char c:SV("auoe"))a[k+c]=v+a[string("x")+(c=='e'?"":"y")+c];
        }
        for(auto [k,v]:std::unordered_map<string,string>{{"f","ふ"},{"v","ゔ"},{"w","う"},{"ts","つ"},{"th","て"},{"dh","で"},{"kw","く"},{"gw","ぐ"},{"tw","と"},{"dw","ど"}})
            for(char c:SV("aiueo"))a[k+c]=v+a[string("x")+c];
        for(auto [k,v]:std::unordered_map<string,string>{{"wa","わ"},{"wo","を"},{"wu","う"},{"shi","し"},{"chi","ち"},{"tsu","つ"},{"ji","じ"},{"fu","ふ"},{"vu","ゔ"},{"xtsu","っ"},{"ltsu","っ"},{"xtu","っ"},{"ltu","っ"},{"ye","いぇ"},{"-","ー"}})a[k]=v;
        return a;
    }();
    return table;
}
// Romanization is immutable. Walk a dense table without temporary strings
// or repeated hashing of each possible syllable length.
struct RomanTrie {
    struct Row { std::array<uint16_t,27> edges{}; SV text; };
    std::vector<Row> rows{1};
    RomanTrie(){
        for(auto& [key,text]:syllables()){
            size_t n=0;
            for(char c:key){
                size_t d=c=='-'?26:c-'a';
                if(!rows[n].edges[d]){
                    rows[n].edges[d]=uint16_t(rows.size());
                    rows.emplace_back();
                }
                n=rows[n].edges[d];
            }
            rows[n].text=text;
        }
    }
};
struct Syllable {SV text;size_t end;};
inline Syllable syllable(SV s,size_t i){
    char x=s[i],y=i+1<s.size()?s[i+1]:0;
    if(Byte(x)>=128){
        auto a=s.substr(i,next(s,i)-i);
        if((a>="ぁ"&&a<="ゖ")||a=="ー")return {a,i+a.size()};
        return {{},i};
    }
    if(x=='n'){
        if(y=='\'')return {"ん",i+2};
        if(y=='n'){
            char z=i+2<s.size()?s[i+2]:0;
            return {"ん",i+((z&&SV("aiueoy").find(z)!=SV::npos)?1:2)};
        }
        if(!y||SV("aiueoy").find(y)==SV::npos)return {"ん",i+1};
    }
    if((x==y&&letter(x)&&SV("aiueon").find(x)==SV::npos)||(x=='t'&&s.substr(i,3)=="tch"))return {"っ",i+1};
    static const RomanTrie table;
    Syllable best{{},i};
    size_t node=0;
    for(size_t j=i;j<s.size() && j<i+4;j++){
        char c=s[j];
        if(c!='-' && (c<'a'||c>'z'))break;
        node=table.rows[node].edges[c=='-'?26:c-'a'];
        if(!node)break;
        SV text=table.rows[node].text;
        if(!text.empty())best={text,j+1};
    }
    return best;
}
inline string fullKana(SV s){
    string r;
    for(size_t i=0;i<s.size();){
        if(s[i]==' '||s[i]=='\''){++i;continue;}
        auto a=syllable(s,i);
        if(a.text.empty())return {};
        r+=a.text;i=a.end;
    }
    return r;
}
}
