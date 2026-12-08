#pragma once
#include <cstddef>
#include <string_view>

// Structural completion only; grammar and Kotlin schema validation remain required.
class JsonObjectStop {
    bool started_=false, in_string_=false, escaped_=false, invalid_=false;
    unsigned depth_=0;
public:
    bool consume(std::string_view piece, std::size_t& keep) {
        keep=piece.size();
        if(invalid_)return false;
        for(std::size_t i=0;i<piece.size();++i){
            char c=piece[i];
            if(!started_){
                if(c==' '||c=='\t'||c=='\n'||c=='\r')continue;
                if(c!='{'){invalid_=true;return false;}
                started_=true;depth_=1;continue;
            }
            if(in_string_){
                if(escaped_)escaped_=false;
                else if(c=='\\')escaped_=true;
                else if(c=='"')in_string_=false;
            }else{
                if(c=='"')in_string_=true;
                else if(c=='{')++depth_;
                else if(c=='}'&&--depth_==0){keep=i+1;return true;}
            }
        }
        return false;
    }
};
