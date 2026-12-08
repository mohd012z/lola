#include "json_object_stop.h"
#include <cassert>
#include <string>
int main(){
    std::size_t n=0;
    JsonObjectStop a;
    assert(!a.consume("{\"path\":\"A.kt\",\"before\":\"",n));
    assert(!a.consume("a } { \\",n));
    assert(!a.consume("\"still string\",\"after\":\"x\" ",n));
    assert(a.consume("}\n\n\n",n)&&n==1);
    JsonObjectStop b;
    assert(!b.consume(" \t",n));
    const std::string nested="{\"nested\":{\"x\":\"}\"}}";
    assert(b.consume(nested+"  ",n)&&n==nested.size());
    JsonObjectStop c;
    assert(!c.consume("{\"x\":\"unterminated }",n));
    JsonObjectStop d;
    assert(!d.consume("not an object",n));
    assert(!d.consume("{}",n));
}
