CC ?= cc
CFLAGS ?= -O2 -Wall -Wextra

.PHONY: all run clean
all: hello

hello: main.c
	$(CC) $(CFLAGS) -o $@ $<

run: hello
	./hello

clean:
	rm -f hello
