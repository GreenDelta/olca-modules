package org.openlca.sd.eqn;

import java.util.List;

import org.openlca.sd.model.Id;

/// Describes a function that can be called in an equation.
public record EqnFunction(String name, String params, String description) {

	private static final List<EqnFunction> ALL = List.of(
		fn("ABS", "x", "The absolute value of x"),
		fn("ACOS", "x", "The arc cosine of x in radians; same as ARCCOS"),
		fn("ARCCOS", "x", "The arc cosine of x in radians"),
		fn("ARCSIN", "x", "The arc sine of x in radians"),
		fn("ARCTAN", "x", "The arc tangent of x in radians"),
		fn("ASIN", "x", "The arc sine of x in radians; same as ARCSIN"),
		fn("ATAN", "x", "The arc tangent of x in radians; same as ARCTAN"),
		fn("COS", "x", "The cosine of x, with x in radians"),
		fn("EXP", "x", "Euler's number e raised to the power of x"),
		fn("EXPRND", "mean", "A random number of an exponential distribution"),
		fn("INIT", "variable", "The initial value of a variable"),
		fn("INT", "x", "The largest integer that is less than or equal to x"),
		fn("LN", "x", "The natural logarithm of x"),
		fn("LOG10", "x", "The base-10 logarithm of x"),
		fn("LOGNORMAL", "mean, sd", "A random number of a log-normal"
			+ " distribution with the given mean and standard deviation"),
		fn("MAX", "x, y, ...", "The largest of the given values, or the largest"
			+ " element of an array"),
		fn("MIN", "x, y, ...", "The smallest of the given values, or the smallest"
			+ " element of an array"),
		fn("NORMAL", "mean, sd", "A random number of a normal distribution with"
			+ " the given mean and standard deviation"),
		fn("POISSON", "mean", "A random number of a Poisson distribution"),
		fn("RANDOM", "min, max", "A uniformly distributed random number between"
			+ " min and max"),
		fn("SIN", "x", "The sine of x, with x in radians"),
		fn("SQRT", "x", "The square root of x"),
		fn("SUM", "x, y, ...", "The sum of the given values, or the sum of the"
			+ " elements of an array"),
		fn("TAN", "x", "The tangent of x, with x in radians")
	);

	private static EqnFunction fn(String name, String params, String description) {
		return new EqnFunction(name, params, description);
	}

	/// Returns the available functions, ordered by their names.
	public static List<EqnFunction> all() {
		return ALL;
	}

	public Id id() {
		return Id.of(name);
	}

	public String signature() {
		return name + "(" + params + ")";
	}
}
